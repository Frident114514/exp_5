package edu.szu.moments.media;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import edu.szu.moments.media.MediaModels.*;
import edu.szu.moments.posts.*;
import edu.szu.moments.posts.PostModels.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

@Service
@Transactional(readOnly = true)
public class MediaService implements MediaPort {
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CommentMediaAccess commentAccess;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DishMediaAccess dishAccess;
    private final MediaRepository repository;
    private final MediaInspector inspector;
    private final MediaStorage storage;
    private final MediaProperties properties;
    private final IdentityPort identity;
    private final PostAccess postAccess;
    private final ThumbnailService thumbnailService;
    private final VideoStreamService videoStreamService;
    private final Clock clock;

    public MediaService(MediaRepository repository, MediaInspector inspector, MediaStorage storage,
                        MediaProperties properties, IdentityPort identity, PostAccess postAccess,
                        ThumbnailService thumbnailService, VideoStreamService videoStreamService,
                        @Qualifier("mediaClock") Clock clock) {
        this.repository = repository;
        this.inspector = inspector;
        this.storage = storage;
        this.properties = properties;
        this.identity = identity;
        this.postAccess = postAccess;
        this.thumbnailService = thumbnailService;
        this.videoStreamService = videoStreamService;
        this.clock = clock;
    }

    @Transactional
    public UploadedMedia upload(MultipartFile file) {
        Actor actor = requireRole(Role.USER);
        identity.lockActiveActor(actor);
        InspectedFile inspected = inspector.inspect(file);
        Instant now = clock.instant();
        String storageKey = storage.store(file, inspected.extension(), now);
        registerRollbackFileCleanup(storageKey);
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

    public MediaContentDescriptor inspectPublishedContent(long mediaId, String rangeHeader) {
        MediaEntity entity = requirePublishedMedia(mediaId);
        long totalSize = entity.getFileSize();
        String etag = buildWeakOrStrongEtag(entity);
        if (rangeHeader == null || rangeHeader.isBlank()) {
            ByteRange full = new ByteRange(0, totalSize - 1, totalSize);
            return new MediaContentDescriptor(
                entity.getId(),
                entity.getMimeType(),
                entity.getStorageKey(),
                totalSize,
                etag,
                full,
                false
            );
        }
        ByteRange range = RangeParser.parse(rangeHeader, totalSize);
        return new MediaContentDescriptor(
            entity.getId(),
            entity.getMimeType(),
            entity.getStorageKey(),
            totalSize,
            etag,
            range,
            true
        );
    }

    public MediaStream readPublishedContent(long mediaId, String rangeHeader) {
        MediaContentDescriptor desc = inspectPublishedContent(mediaId, rangeHeader);
        byte[] bytes = storage.readRange(desc.storageKey(), desc.range().start(), desc.range().length());
        return new MediaStream(desc.mimeType(), desc.totalSize(), desc.range(), desc.partial(), bytes);
    }

    public ThumbnailResult readPublishedThumbnail(long mediaId) {
        MediaEntity entity = requirePublishedMedia(mediaId);
        return thumbnailService.getOrGenerate(entity);
    }

    public MediaMetaView getPublishedMeta(long mediaId) {
        MediaEntity entity = requirePublishedMedia(mediaId);
        String sha256 = storage.computeSha256(entity.getStorageKey());
        String thumbUrl = properties.coverUrl(mediaId);
        String hlsUrl = entity.getType() == MediaType.VIDEO ? properties.hlsUrl(mediaId) : null;
        VideoProbeInfo videoInfo = videoStreamService.probe(entity);
        return new MediaMetaView(
            entity.getId(),
            entity.getType(),
            entity.getMimeType(),
            entity.getFileSize(),
            sha256,
            properties.contentUrl(mediaId),
            thumbUrl,
            hlsUrl,
            videoInfo
        );
    }

    /**
     * 发布建议素材的短事务校验：只读查询归属、状态、是否过期并返回 storageKey，
     * 不在事务内读取图片或调用 FFmpeg；文件处理由调用方在事务提交后执行。
     */
    public List<MediaAnalysisCandidate> inspectForSuggestion(long actorId, List<Long> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return List.of();
        }
        List<Long> requested = mediaIds.stream().distinct().sorted().toList();
        Map<Long, MediaEntity> byId = new HashMap<>();
        repository.findAllById(requested).forEach(m -> byId.put(m.getId(), m));
        Instant now = clock.instant();
        Instant pendingCutoff = now.minus(Duration.ofHours(Math.max(1L, properties.getPendingExpireHours())));
        List<MediaAnalysisCandidate> result = new ArrayList<>();
        for (long id : requested) {
            MediaEntity entity = byId.get(id);
            if (entity == null || entity.getStatus() == MediaStatus.DELETED) {
                throw MediaFailure.invalidFile("素材不存在或已删除：" + id);
            }
            if (entity.getUploadedBy() != actorId) {
                throw MediaFailure.invalidFile("不能使用他人上传的素材");
            }
            if (entity.getStatus() == MediaStatus.PENDING
                    && entity.getCreatedAt() != null && entity.getCreatedAt().isBefore(pendingCutoff)) {
                throw MediaFailure.invalidFile("素材已过期，请重新上传");
            }
            result.add(new MediaAnalysisCandidate(
                entity.getId(),
                entity.getType(),
                entity.getStatus(),
                entity.getStorageKey(),
                entity.getCreatedAt()
            ));
        }
        return result;
    }

    /**
     * 供发布联合建议读取素材原始内容用：返回本地 storageKey（不接受任何远程 URL）。
     * 仅返回仍存在的文件路径键，缺失抛 MediaFailure，避免模型读取到无效素材。
     */
    public String getStorageKeyForAnalysis(long mediaId) {
        MediaEntity entity = repository.findById(mediaId)
            .orElseThrow(() -> MediaFailure.invalidFile("素材不存在"));
        if (entity.getStatus() == MediaStatus.DELETED || !storage.exists(entity.getStorageKey())) {
            throw MediaFailure.invalidFile("素材不存在或已删除");
        }
        return entity.getStorageKey();
    }

    /**
     * 批量读取公开可见媒体的轻量摘要（直接返回封面 URL 与缓存时长/宽高，避免列表页逐条下载完整视频）。
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<MediaSummaryView> getPublishedSummaries(List<Long> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return List.of();
        }
        List<Long> requested = mediaIds.stream()
            .filter(id -> id != null && id > 0)
            .distinct()
            .limit(50)
            .toList();
        if (requested.isEmpty()) {
            return List.of();
        }
        Map<Long, MediaEntity> byId = new HashMap<>();
        repository.findAllById(requested).forEach(m -> byId.put(m.getId(), m));

        Set<Long> visiblePostIds = new HashSet<>();
        List<MediaSummaryView> results = new ArrayList<>();
        for (Long id : requested) {
            MediaEntity entity = byId.get(id);
            if (entity == null || entity.getStatus() != MediaStatus.ACTIVE || entity.getPostId() == null) {
                continue;
            }
            if (!visiblePostIds.contains(entity.getPostId())) {
                try {
                    postAccess.requireVisible(entity.getPostId());
                    visiblePostIds.add(entity.getPostId());
                } catch (RuntimeException ex) {
                    continue;
                }
            }
            if (!storage.exists(entity.getStorageKey())) {
                continue;
            }
            Double durationSeconds = null;
            Integer width = null;
            Integer height = null;
            if (entity.getType() == MediaType.VIDEO) {
                VideoProbeInfo probe = videoStreamService.probe(entity);
                if (probe != null) {
                    durationSeconds = probe.durationSeconds();
                    width = probe.width();
                    height = probe.height();
                }
            }
            results.add(new MediaSummaryView(
                entity.getId(),
                entity.getType(),
                properties.contentUrl(entity.getId()),
                properties.coverUrl(entity.getId()),
                durationSeconds,
                width,
                height
            ));
        }
        return results;
    }

    public String getPublishedHlsPlaylist(long mediaId) {
        MediaEntity entity = requirePublishedMedia(mediaId);
        return videoStreamService.getOrBuildPlaylist(entity);
    }

    public byte[] readPublishedHlsSegment(long mediaId, String segmentName) {
        MediaEntity entity = requirePublishedMedia(mediaId);
        return videoStreamService.readHlsSegment(entity, segmentName);
    }

    @Transactional
    public MediaStorageStats storageStats() {
        Actor actor = requireRole(Role.ADMIN);
        identity.lockActiveActor(actor);
        Instant cutoff = clock.instant().minus(Duration.ofHours(properties.getPendingExpireHours()));
        long pending = repository.countByStatus(MediaStatus.PENDING);
        long active = repository.countByStatus(MediaStatus.ACTIVE);
        long deleted = repository.countByStatus(MediaStatus.DELETED);
        long imageBytes = repository.sumActiveAndPendingBytesByType(MediaType.IMAGE);
        long videoBytes = repository.sumActiveAndPendingBytesByType(MediaType.VIDEO);
        long expiredPending = repository.countExpiredPending(cutoff);
        return new MediaStorageStats(
            pending + active + deleted,
            pending,
            active,
            deleted,
            imageBytes,
            videoBytes,
            expiredPending,
            storage.usableSpaceBytes(),
            storage.storageWritable(),
            videoStreamService.isFfmpegAvailable()
        );
    }

    @Transactional
    public CleanupSummary adminCleanupExpired() {
        Actor actor = requireRole(Role.ADMIN);
        identity.lockActiveActor(actor);
        return cleanupExpiredPending();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<MediaCandidate> lockAndInspect(List<Long> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return List.of();
        }
        List<Long> sortedIds = mediaIds.stream().distinct().sorted().toList();
        return repository.lockByIds(sortedIds).stream()
            .filter(entity -> storage.exists(entity.getStorageKey()))
            .map(entity -> new MediaCandidate(
                entity.getId(),
                entity.getUploadedBy(),
                entity.getPostId(),
                entity.getType(),
                entity.getStatus()
            ))
            .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void replaceBindings(long actorId, long postId, List<Long> mediaIds, Instant now) {
        List<Long> requested = mediaIds == null ? List.of() : mediaIds;
        if (requested.size() > 9 || new HashSet<>(requested).size() != requested.size()) {
            throw PostFailure.invalid("媒体数量或 ID 无效");
        }

        List<MediaEntity> currentBound = repository.lockActiveByPostId(postId);
        Set<Long> allToLock = new TreeSet<>(requested);
        currentBound.forEach(m -> allToLock.add(m.getId()));

        Map<Long, MediaEntity> lockedById = new HashMap<>();
        if (!allToLock.isEmpty()) {
            repository.lockByIds(allToLock).forEach(m -> lockedById.put(m.getId(), m));
        }

        int images = 0;
        int videos = 0;
        for (long id : requested) {
            MediaEntity item = lockedById.get(id);
            if (item == null || item.getStatus() == MediaStatus.DELETED || !storage.exists(item.getStorageKey())) {
                throw new PostFailure(404, "NOT_FOUND", "媒体不存在");
            }
            if (item.getUploadedBy() != actorId) {
                throw PostFailure.forbidden("不能使用他人上传的媒体");
            }
            if (item.getStatus() == MediaStatus.ACTIVE && !java.util.Objects.equals(item.getPostId(), postId)) {
                throw PostFailure.conflict("媒体已绑定其他动态");
            }
            if (item.getType() == MediaType.IMAGE) {
                images++;
            } else if (item.getType() == MediaType.VIDEO) {
                videos++;
            }
        }
        if ((images > 0 && videos > 0) || videos > 1) {
            throw PostFailure.invalid("只能选择 1–9 张图片或 1 个视频");
        }

        Set<Long> requestedSet = new HashSet<>(requested);
        for (MediaEntity existing : currentBound) {
            if (!requestedSet.contains(existing.getId())) {
                existing.unbindToPending(now);
            }
        }
        List<MediaEntity> videosToPrewarm = new ArrayList<>();
        for (int i = 0; i < requested.size(); i++) {
            MediaEntity target = lockedById.get(requested.get(i));
            target.bindToPost(postId, i, now);
            if (target.getType() == MediaType.VIDEO) {
                videosToPrewarm.add(target);
            }
        }
        repository.flush();
        scheduleVideoMetadataPrewarm(videosToPrewarm);
    }

    private void scheduleVideoMetadataPrewarm(List<MediaEntity> videos) {
        if (videos.isEmpty()) {
            return;
        }
        Runnable task = () -> {
            for (MediaEntity video : videos) {
                try {
                    videoStreamService.probe(video);
                    thumbnailService.prewarmCover(video);
                } catch (Exception ignored) {
                    // 封面/元数据预热失败不影响主链路
                }
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    @Override
    public Map<Long, List<MediaView>> findByPostIds(Set<Long> postIds) {
        Map<Long, List<MediaView>> result = new HashMap<>();
        if (postIds == null || postIds.isEmpty()) {
            return result;
        }
        postIds.forEach(id -> result.put(id, new ArrayList<>()));
        for (MediaEntity entity : repository.findActiveByPostIds(postIds)) {
            result.get(entity.getPostId()).add(new MediaView(
                entity.getId(),
                entity.getType(),
                properties.contentUrl(entity.getId()),
                entity.getType() == MediaType.IMAGE
                    ? properties.thumbnailUrl(entity.getId()) : properties.coverUrl(entity.getId())
            ));
        }
        return result;
    }

    @Transactional
    public CleanupSummary cleanupExpiredPending() {
        Instant now = clock.instant();
        Instant cutoff = now.minus(Duration.ofHours(properties.getPendingExpireHours()));
        List<MediaEntity> expired = new java.util.ArrayList<>(repository.lockExpiredPending(cutoff));
        if (commentAccess != null) {
            var ids = commentAccess.deletedAttachments();
            if (!ids.isEmpty()) expired.addAll(repository.lockByIds(ids));
        }
        List<Long> cleanedIds = new ArrayList<>();
        for (MediaEntity entity : expired) {
            storage.deleteWithDerived(entity.getId(), entity.getStorageKey());
            entity.markDeleted(now);
            cleanedIds.add(entity.getId());
        }
        repository.flush();
        storage.cleanupExpiredMultipartSessions(cutoff);
        return new CleanupSummary(cleanedIds.size(), List.copyOf(cleanedIds));
    }

    private MediaEntity requirePublishedMedia(long mediaId) {
        MediaEntity entity = repository.findById(mediaId).orElseThrow(MediaFailure::notFound);
        if (entity.getStatus() == MediaStatus.PENDING && entity.getType() == MediaType.IMAGE) {
            try {
                if (identity.requireActor().id() != entity.getUploadedBy()) throw MediaFailure.notFound();
            } catch (PostFailure unauthenticated) {
                throw MediaFailure.notFound();
            }
        } else if (entity.getStatus() != MediaStatus.ACTIVE) {
            throw MediaFailure.notFound();
        } else if (entity.getPostId() != null) {
            postAccess.requireVisible(entity.getPostId());
        } else {
            Optional<Boolean> dish = dishAccess != null && entity.getType() == MediaType.IMAGE
                ? dishAccess.approved(mediaId, entity.getUploadedBy()) : Optional.empty();
            if (dish.isEmpty()) {
                if (commentAccess == null) throw MediaFailure.notFound();
                postAccess.requireVisible(commentAccess.visibleParent(mediaId));
            } else if (!dish.get()) {
                try {
                    Actor actor = identity.requireActor();
                    if (actor.role() != Role.ADMIN && actor.id() != entity.getUploadedBy()) {
                        throw MediaFailure.notFound();
                    }
                } catch (PostFailure unauthenticated) {
                    throw MediaFailure.notFound();
                }
            }
        }
        if (!storage.exists(entity.getStorageKey())) {
            throw MediaFailure.notFound();
        }
        return entity;
    }

    private String buildWeakOrStrongEtag(MediaEntity entity) {
        return "\"m-" + entity.getId() + "-" + entity.getFileSize() + "-" + entity.getCreatedAt().toEpochMilli() + "\"";
    }

    private Actor requireRole(Role expectedRole) {
        Actor actor = identity.requireActor();
        if (actor == null || actor.id() < 1 || actor.role() == null) {
            throw PostFailure.unauthenticated();
        }
        if (actor.role() != expectedRole) {
            throw PostFailure.forbidden("当前角色无权执行此操作");
        }
        return actor;
    }

    private void registerRollbackFileCleanup(String storageKey) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        storage.deleteIfExists(storageKey);
                    }
                }
            });
        }
    }
}
