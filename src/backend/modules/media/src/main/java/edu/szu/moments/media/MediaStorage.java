package edu.szu.moments.media;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
public class MediaStorage {
    private static final DateTimeFormatter DATE_DIR = DateTimeFormatter.ofPattern("yyyy/MM/dd")
        .withZone(ZoneOffset.UTC);
    private static final int STREAM_BUFFER_BYTES = 64 * 1024;

    private final MediaProperties properties;

    public MediaStorage(MediaProperties properties) {
        this.properties = properties;
    }

    public Path rootDir() {
        return Paths.get(properties.getStorageDir()).toAbsolutePath().normalize();
    }

    public Path derivedDir(String category) {
        Path root = rootDir();
        Path resolved = root.resolve(".derived").resolve(category).normalize();
        if (!resolved.startsWith(root)) {
            throw MediaFailure.invalidFile("非法的派生缓存目录");
        }
        return resolved;
    }

    public String generateStorageKey(String safeExtension, Instant now) {
        return DATE_DIR.format(now) + "/" + UUID.randomUUID().toString().toLowerCase() + "." + safeExtension;
    }

    public Path resolveSafePath(String storageKey) {
        if (storageKey == null || storageKey.isBlank() || storageKey.contains("..") || storageKey.startsWith("/")) {
            throw MediaFailure.invalidFile("非法的媒体存储键");
        }
        Path root = rootDir();
        Path resolved = root.resolve(storageKey).normalize();
        if (!resolved.startsWith(root)) {
            throw MediaFailure.invalidFile("检测到非法的媒体目录访问");
        }
        return resolved;
    }

    public String store(MultipartFile file, String safeExtension, Instant now) {
        String storageKey = generateStorageKey(safeExtension, now);
        Path target = resolveSafePath(storageKey);
        try {
            Files.createDirectories(target.getParent());
            try (InputStream in = file.getInputStream();
                 OutputStream out = Files.newOutputStream(target)) {
                in.transferTo(out);
            }
            return storageKey;
        } catch (Exception ex) {
            deleteIfExists(storageKey);
            throw MediaFailure.storageFailure("媒体文件写入失败");
        }
    }

    public boolean exists(String storageKey) {
        try {
            Path path = resolveSafePath(storageKey);
            return Files.exists(path) && Files.isRegularFile(path);
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * 返回基于 FileChannel 的有界流式 Resource，由 Spring ResourceHttpMessageConverter 按固定缓冲区分段写出，
     * 避免将 50MB 视频整文件读入堆内存，同时保持同步流式兼容 MockMvc 与 Servlet 容器。
     */
    public Resource openRangeResource(String storageKey, long start, long length) {
        Path path = resolveSafePath(storageKey);
        if (!Files.exists(path) || !Files.isRegularFile(path)) {
            throw MediaFailure.notFound();
        }
        return new AbstractResource() {
            @Override
            public String getDescription() {
                return "MediaRangeResource[" + storageKey + ":" + start + "+" + length + "]";
            }

            @Override
            public long contentLength() {
                return length;
            }

            @Override
            public InputStream getInputStream() throws IOException {
                FileChannel channel = FileChannel.open(path, StandardOpenOption.READ);
                try {
                    channel.position(start);
                    return new BoundedChannelInputStream(channel, length);
                } catch (IOException | RuntimeException ex) {
                    channel.close();
                    throw ex;
                }
            }
        };
    }

    private static final class BoundedChannelInputStream extends FilterInputStream {
        private final FileChannel channel;
        private long remaining;

        private BoundedChannelInputStream(FileChannel channel, long remaining) {
            super(Channels.newInputStream(channel));
            this.channel = channel;
            this.remaining = remaining;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int b = super.read();
            if (b >= 0) {
                remaining--;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int toRead = (int) Math.min(len, remaining);
            int n = super.read(b, off, toRead);
            if (n > 0) {
                remaining -= n;
            }
            return n;
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                channel.close();
            }
        }
    }

    /**
     * 使用 64KB 恒定缓冲区通过 FileChannel 流式输出指定字节区间，避免将 50MB 视频整文件加载到堆内存。
     */
    public void writeRangeTo(String storageKey, long start, long length, OutputStream out) throws IOException {
        Path path = resolveSafePath(storageKey);
        if (!Files.exists(path) || !Files.isRegularFile(path)) {
            throw MediaFailure.notFound();
        }
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            channel.position(start);
            byte[] array = new byte[STREAM_BUFFER_BYTES];
            ByteBuffer buffer = ByteBuffer.wrap(array);
            long remaining = length;
            while (remaining > 0) {
                buffer.clear();
                int toRead = (int) Math.min(array.length, remaining);
                buffer.limit(toRead);
                int read = channel.read(buffer);
                if (read < 0) {
                    throw MediaFailure.storageFailure("媒体文件字节长度异常");
                }
                if (read == 0) {
                    continue;
                }
                out.write(array, 0, read);
                remaining -= read;
            }
            out.flush();
        }
    }

    public byte[] readRange(String storageKey, long start, long length) {
        Path path = resolveSafePath(storageKey);
        if (!Files.exists(path) || !Files.isRegularFile(path)) {
            throw MediaFailure.notFound();
        }
        try (RandomAccessFile raf = new RandomAccessFile(path.toFile(), "r")) {
            raf.seek(start);
            int count = Math.toIntExact(length);
            byte[] buffer = new byte[count];
            int offset = 0;
            while (offset < count) {
                int read = raf.read(buffer, offset, count - offset);
                if (read < 0) {
                    break;
                }
                offset += read;
            }
            if (offset < count) {
                throw MediaFailure.storageFailure("媒体文件字节长度异常");
            }
            return buffer;
        } catch (MediaFailure ex) {
            throw ex;
        } catch (IOException ex) {
            throw MediaFailure.storageFailure("媒体文件读取失败");
        }
    }

    public String computeSha256(String storageKey) {
        Path path = resolveSafePath(storageKey);
        if (!Files.exists(path) || !Files.isRegularFile(path)) {
            throw MediaFailure.notFound();
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[STREAM_BUFFER_BYTES];
            try (InputStream in = Files.newInputStream(path)) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException ex) {
            throw MediaFailure.storageFailure("计算媒体校验摘要失败");
        }
    }

    public boolean deleteIfExists(String storageKey) {
        try {
            return Files.deleteIfExists(resolveSafePath(storageKey));
        } catch (Exception ignored) {
            return false;
        }
    }

    public void deleteWithDerived(long mediaId, String storageKey) {
        deleteIfExists(storageKey);
        deletePathTree(derivedDir("thumbs").resolve(mediaId + ".jpg"));
        deletePathTree(derivedDir("hls").resolve(String.valueOf(mediaId)));
    }

    private void deletePathTree(Path path) {
        try {
            if (!Files.exists(path)) {
                return;
            }
            if (Files.isDirectory(path)) {
                try (Stream<Path> walk = Files.walk(path)) {
                    walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (IOException ignored) {}
                    });
                }
            } else {
                Files.deleteIfExists(path);
            }
        } catch (Exception ignored) {
        }
    }

    public long usableSpaceBytes() {
        try {
            Path root = rootDir();
            Files.createDirectories(root);
            FileStore store = Files.getFileStore(root);
            return store.getUsableSpace();
        } catch (Exception ignored) {
            return -1L;
        }
    }

    public boolean storageWritable() {
        try {
            Path root = rootDir();
            Files.createDirectories(root);
            return Files.isDirectory(root) && Files.isWritable(root);
        } catch (Exception ignored) {
            return false;
        }
    }
}
