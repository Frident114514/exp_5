package edu.szu.moments.media;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import edu.szu.moments.media.MediaModels.*;
import edu.szu.moments.posts.IdentityPort;
import edu.szu.moments.posts.PostFailure;
import edu.szu.moments.posts.PostModels.Actor;
import edu.szu.moments.posts.PostModels.Role;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 大视频分片上传与断点续传服务：
 * - 完全基于现有存储目录 (.multipart/{uploadId}/) 与 MediaCleanupTask 24h 清理，无需改公共表或迁移；
 * - complete 合并阶段复用 MediaInspector 执行 16 字节魔数与总大小强校验，输出标准 UploadedMedia，与原有上传/绑定/MP4解析/HLS 100% 兼容。
 */
@Service
public class MultipartUploadService {
    private static final String SESSION_FILE = "session.properties";

    private final MediaRepository repository;
    private final MediaInspector inspector;
    private final MediaStorage storage;
    private final MediaProperties properties;
    private final IdentityPort identity;
    private final Clock clock;
    private final ConcurrentHashMap<String, Object> sessionLocks = new ConcurrentHashMap<>();

    public MultipartUploadService(MediaRepository repository,
                                 MediaInspector inspector,
                                 MediaStorage storage,
                                 MediaProperties properties,
                                 IdentityPort identity,
                                 @Qualifier("mediaClock") Clock clock) {
        this.repository = repository;
        this.inspector = inspector;
        this.storage = storage;
        this.properties = properties;
        this.identity = identity;
        this.clock = clock;
    }

    @Transactional
    public MultipartInitResponse init(MultipartInitRequest request) {
        Actor actor = requireUser();
        identity.lockActiveActor(actor);
        if (request == null) {
            throw MediaFailure.invalidFile("分片初始化参数不能为空");
        }
        if (request.totalParts() < 1 || request.totalParts() > properties.getMultipartMaxParts()) {
            throw MediaFailure.invalidFile("分片总数必须在 1 到 " + properties.getMultipartMaxParts() + " 之间");
        }
        PrecheckedInit prechecked = inspector.precheckMultipartInit(
            request.fileName(),
            request.mimeType(),
            request.totalSize()
        );
        String uploadId = UUID.randomUUID().toString().replace("-", "");
        Instant now = clock.instant();
        SessionMeta meta = new SessionMeta(
            uploadId,
            actor.id(),
            prechecked.fileName(),
            prechecked.mimeType(),
            request.totalSize(),
            request.totalParts(),
            now,
            now
        );
        Path sessionDir = storage.resolveMultipartDir(uploadId);
        try {
            Files.createDirectories(sessionDir);
            writeSessionMeta(sessionDir, meta);
        } catch (IOException ex) {
            storage.deleteMultipartDir(uploadId);
            throw MediaFailure.storageFailure("创建分片上传会话失败");
        }
        long effectiveMaxPartBytes = Math.min(properties.getMultipartMaxPartBytes(), properties.getMaxVideoBytes());
        return new MultipartInitResponse(
            uploadId,
            meta.fileName(),
            meta.mimeType(),
            meta.totalSize(),
            meta.totalParts(),
            effectiveMaxPartBytes,
            List.of(),
            now
        );
    }

    public MultipartPartResponse uploadPart(String uploadId, int partNumber, InputStream body, long declaredLength) {
        Actor actor = requireUser();
        // Part bytes are temporary. The completion transaction rechecks the actor
        // before publishing a media record without locking the user during network I/O.
        Object lock = sessionLocks.computeIfAbsent(uploadId, ignored -> new Object());
        synchronized (lock) {
            SessionMeta meta = requireOwnedSession(uploadId, actor.id());
            if (partNumber < 1 || partNumber > meta.totalParts()) {
                throw MediaFailure.invalidFile("分片序号超出范围 [1, " + meta.totalParts() + "]");
            }

            long otherPartsBytes = sumUploadedBytesExcluding(uploadId, meta.totalParts(), partNumber);
            long remainingForSession = meta.totalSize() - otherPartsBytes;
            long remainingForCap = properties.getMaxVideoBytes() - otherPartsBytes;
            if (remainingForSession <= 0 || remainingForCap <= 0) {
                throw MediaFailure.fileTooLarge("累计分片大小超过允许上限");
            }
            if (declaredLength > 0 && (declaredLength > remainingForSession || declaredLength > remainingForCap)) {
                throw MediaFailure.fileTooLarge("累计分片大小超过允许上限");
            }
            long effectiveLimit = Math.min(
                properties.getMultipartMaxPartBytes(),
                Math.min(remainingForSession, remainingForCap)
            );

            StoredPart stored = storage.writePartAtomically(uploadId, partNumber, body, effectiveLimit);
            Instant now = clock.instant();
            writeSessionMetaSafe(
                storage.resolveMultipartDir(uploadId),
                meta.withUpdatedAt(now)
            );

            PartScan scan = scanParts(uploadId, meta.totalParts());
            return new MultipartPartResponse(
                uploadId,
                partNumber,
                stored.size(),
                stored.sha256(),
                scan.uploadedParts(),
                scan.uploadedBytes()
            );
        }
    }

    public MultipartSessionStatus status(String uploadId) {
        Actor actor = requireUser();
        SessionMeta meta = requireOwnedSession(uploadId, actor.id());
        PartScan scan = scanParts(uploadId, meta.totalParts());
        return new MultipartSessionStatus(
            meta.uploadId(),
            meta.fileName(),
            meta.mimeType(),
            meta.totalSize(),
            meta.totalParts(),
            scan.uploadedParts(),
            scan.missingParts(),
            scan.uploadedBytes(),
            meta.createdAt(),
            meta.updatedAt()
        );
    }

    @Transactional
    public UploadedMedia complete(String uploadId) {
        Actor actor = requireUser();
        identity.lockActiveActor(actor);
        Object lock = sessionLocks.computeIfAbsent(uploadId, ignored -> new Object());
        synchronized (lock) {
            SessionMeta meta = requireOwnedSession(uploadId, actor.id());
            PartScan scan = scanParts(uploadId, meta.totalParts());
            if (!scan.missingParts().isEmpty()) {
                throw MediaFailure.invalidFile("存在尚未上传完成的分片: " + scan.missingParts());
            }
            if (scan.uploadedBytes() != meta.totalSize()) {
                throw MediaFailure.invalidFile("分片总大小与初始化声明不一致");
            }

            List<Path> orderedParts = new ArrayList<>(meta.totalParts());
            for (int i = 1; i <= meta.totalParts(); i++) {
                orderedParts.add(storage.resolveMultipartPart(uploadId, i));
            }

            InspectedFile inspected;
            try {
                byte[] header16 = storage.readLeadingBytes(orderedParts, 16);
                inspected = inspector.inspectMetadataAndHeader(
                    meta.fileName(),
                    meta.mimeType(),
                    header16,
                    scan.uploadedBytes()
                );
            } catch (MediaFailure ex) {
                if (ex.status() == 415 || ex.status() == 413) {
                    storage.deleteMultipartDir(uploadId);
                    sessionLocks.remove(uploadId);
                }
                throw ex;
            }

            Instant now = clock.instant();
            String storageKey = storage.mergePartsToStorage(orderedParts, inspected.extension(), now);
            registerPostCommitCleanup(uploadId, storageKey);
            try {
                MediaEntity entity = new MediaEntity(
                    actor.id(),
                    inspected.type(),
                    inspected.mimeType(),
                    inspected.originalName(),
                    inspected.size(),
                    storageKey,
                    now
                );
                repository.saveAndFlush(entity);
                if (!TransactionSynchronizationManager.isSynchronizationActive()) {
                    storage.deleteMultipartDir(uploadId);
                    sessionLocks.remove(uploadId);
                }
                String url = properties.contentUrl(entity.getId());
                return new UploadedMedia(
                    entity.getId(),
                    entity.getId(),
                    entity.getType(),
                    entity.getMimeType(),
                    entity.getFileSize(),
                    url,
                    entity.getStatus(),
                    entity.getCreatedAt()
                );
            } catch (RuntimeException ex) {
                storage.deleteIfExists(storageKey);
                throw ex;
            }
        }
    }

    public MultipartAbortResponse abort(String uploadId) {
        Actor actor = requireUser();
        Object lock = sessionLocks.computeIfAbsent(uploadId, ignored -> new Object());
        synchronized (lock) {
            requireOwnedSession(uploadId, actor.id());
            storage.deleteMultipartDir(uploadId);
            sessionLocks.remove(uploadId);
            return new MultipartAbortResponse(uploadId, true);
        }
    }

    private SessionMeta requireOwnedSession(String uploadId, long actorId) {
        Path sessionDir = storage.resolveMultipartDir(uploadId);
        Path metaFile = sessionDir.resolve(SESSION_FILE);
        if (!Files.isDirectory(sessionDir) || !Files.isRegularFile(metaFile)) {
            throw MediaFailure.notFound();
        }
        SessionMeta meta = readSessionMeta(metaFile);
        if (meta.uploaderId() != actorId) {
            throw PostFailure.forbidden("无权操作其他用户的分片上传会话");
        }
        return meta;
    }

    private PartScan scanParts(String uploadId, int totalParts) {
        List<Integer> uploaded = new ArrayList<>();
        List<Integer> missing = new ArrayList<>();
        long bytes = 0L;
        for (int i = 1; i <= totalParts; i++) {
            Path partPath = storage.resolveMultipartPart(uploadId, i);
            if (Files.isRegularFile(partPath)) {
                try {
                    long size = Files.size(partPath);
                    if (size > 0) {
                        uploaded.add(i);
                        bytes += size;
                        continue;
                    }
                } catch (IOException ignored) {
                }
            }
            missing.add(i);
        }
        return new PartScan(List.copyOf(uploaded), List.copyOf(missing), bytes);
    }

    private long sumUploadedBytesExcluding(String uploadId, int totalParts, int excludedPartNumber) {
        long sum = 0L;
        for (int i = 1; i <= totalParts; i++) {
            if (i == excludedPartNumber) {
                continue;
            }
            Path partPath = storage.resolveMultipartPart(uploadId, i);
            if (Files.isRegularFile(partPath)) {
                try {
                    sum += Files.size(partPath);
                } catch (IOException ignored) {
                }
            }
        }
        return sum;
    }

    private void writeSessionMetaSafe(Path sessionDir, SessionMeta meta) {
        try {
            writeSessionMeta(sessionDir, meta);
        } catch (IOException ex) {
            throw MediaFailure.storageFailure("更新分片上传会话失败");
        }
    }

    private void writeSessionMeta(Path sessionDir, SessionMeta meta) throws IOException {
        Properties props = new Properties();
        props.setProperty("uploadId", meta.uploadId());
        props.setProperty("uploaderId", Long.toString(meta.uploaderId()));
        props.setProperty("fileName", meta.fileName());
        props.setProperty("mimeType", meta.mimeType());
        props.setProperty("totalSize", Long.toString(meta.totalSize()));
        props.setProperty("totalParts", Integer.toString(meta.totalParts()));
        props.setProperty("createdAtEpochMilli", Long.toString(meta.createdAt().toEpochMilli()));
        props.setProperty("updatedAtEpochMilli", Long.toString(meta.updatedAt().toEpochMilli()));

        Path target = sessionDir.resolve(SESSION_FILE);
        Path tmp = sessionDir.resolve(SESSION_FILE + ".tmp");
        try (OutputStream out = Files.newOutputStream(tmp);
             var writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
            props.store(writer, null);
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
    }

    private SessionMeta readSessionMeta(Path metaFile) {
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(metaFile);
             var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            props.load(reader);
            return new SessionMeta(
                props.getProperty("uploadId"),
                Long.parseLong(props.getProperty("uploaderId")),
                props.getProperty("fileName", ""),
                props.getProperty("mimeType", ""),
                Long.parseLong(props.getProperty("totalSize")),
                Integer.parseInt(props.getProperty("totalParts")),
                Instant.ofEpochMilli(Long.parseLong(props.getProperty("createdAtEpochMilli"))),
                Instant.ofEpochMilli(Long.parseLong(props.getProperty("updatedAtEpochMilli")))
            );
        } catch (Exception ex) {
            throw MediaFailure.storageFailure("读取分片上传会话元数据失败");
        }
    }

    private Actor requireUser() {
        Actor actor = identity.requireActor();
        if (actor == null || actor.id() < 1 || actor.role() == null) {
            throw PostFailure.unauthenticated();
        }
        if (actor.role() != Role.USER) {
            throw PostFailure.forbidden("当前角色无权执行此操作");
        }
        return actor;
    }

    private void registerPostCommitCleanup(String uploadId, String storageKey) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_COMMITTED) {
                        storage.deleteMultipartDir(uploadId);
                        sessionLocks.remove(uploadId);
                    } else {
                        storage.deleteIfExists(storageKey);
                    }
                }
            });
        }
    }

    private record SessionMeta(
        String uploadId,
        long uploaderId,
        String fileName,
        String mimeType,
        long totalSize,
        int totalParts,
        Instant createdAt,
        Instant updatedAt
    ) {
        SessionMeta withUpdatedAt(Instant next) {
            return new SessionMeta(uploadId, uploaderId, fileName, mimeType, totalSize, totalParts, createdAt, next);
        }
    }

    private record PartScan(List<Integer> uploadedParts, List<Integer> missingParts, long uploadedBytes) {}
}
