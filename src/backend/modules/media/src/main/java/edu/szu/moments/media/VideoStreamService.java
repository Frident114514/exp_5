package edu.szu.moments.media;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import edu.szu.moments.media.MediaModels.VideoProbeInfo;
import edu.szu.moments.media.Mp4BoxParser.ParsedMp4;
import edu.szu.moments.posts.PostModels.MediaType;
import org.springframework.stereotype.Component;

/**
 * X03 视频流处理服务：
 * 1) 当运行环境安装有 FFmpeg 时，优先生成真实 HLS (.m3u8 + .ts) 分片流；
 * 2) 当无 FFmpeg（或无法转码）时，自动优雅降级为标准 RFC 8216 Byte-Range HLS (.m3u8) 播放列表，
 *    切片直接指向支持 HTTP 206 Partial Content 的 /api/v1/media/{id}/content 接口。
 */
@Component
public class VideoStreamService {
    private static final Pattern SAFE_SEGMENT_NAME = Pattern.compile("^[a-zA-Z0-9._-]+$");
    private static final String MODE_FFMPEG = "FFMPEG_HLS";
    private static final String MODE_BYTE_RANGE = "JAVA_BYTERANGE_HLS";

    private final MediaStorage storage;
    private final MediaProperties properties;
    private final boolean ffmpegAvailable;

    public VideoStreamService(MediaStorage storage, MediaProperties properties) {
        this.storage = storage;
        this.properties = properties;
        this.ffmpegAvailable = probeFfmpeg(properties.getFfmpegPath());
    }

    public boolean isFfmpegAvailable() {
        return ffmpegAvailable;
    }

    public VideoProbeInfo probe(MediaEntity entity) {
        if (entity.getType() != MediaType.VIDEO) {
            return null;
        }
        String mode = ffmpegAvailable ? MODE_FFMPEG : MODE_BYTE_RANGE;
        Path cachePath = storage.derivedDir("meta").resolve(entity.getId() + ".properties");
        VideoProbeInfo cached = readCachedProbe(cachePath, mode);
        if (cached != null) {
            return cached;
        }
        Path path = storage.resolveSafePath(entity.getStorageKey());
        ParsedMp4 parsed = Mp4BoxParser.parse(path);
        VideoProbeInfo info = new VideoProbeInfo(
            parsed.durationSeconds(),
            parsed.width(),
            parsed.height(),
            parsed.fastStart(),
            mode
        );
        writeCachedProbe(cachePath, info);
        return info;
    }

    private VideoProbeInfo readCachedProbe(Path cachePath, String mode) {
        if (!Files.isRegularFile(cachePath)) {
            return null;
        }
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(cachePath);
             var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            props.load(reader);
            Double duration = parseNullableDouble(props.getProperty("durationSeconds"));
            Integer width = parseNullableInt(props.getProperty("width"));
            Integer height = parseNullableInt(props.getProperty("height"));
            boolean fastStart = Boolean.parseBoolean(props.getProperty("fastStart", "false"));
            return new VideoProbeInfo(duration, width, height, fastStart, mode);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void writeCachedProbe(Path cachePath, VideoProbeInfo info) {
        try {
            Files.createDirectories(cachePath.getParent());
            Properties props = new Properties();
            if (info.durationSeconds() != null) {
                props.setProperty("durationSeconds", Double.toString(info.durationSeconds()));
            }
            if (info.width() != null) {
                props.setProperty("width", Integer.toString(info.width()));
            }
            if (info.height() != null) {
                props.setProperty("height", Integer.toString(info.height()));
            }
            props.setProperty("fastStart", Boolean.toString(info.fastStart()));
            try (OutputStream out = Files.newOutputStream(cachePath);
                 var writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
                props.store(writer, null);
            }
        } catch (IOException ignored) {
            // Cache miss fallback is harmless
        }
    }

    private static Double parseNullableDouble(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Integer parseNullableInt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    public String getOrBuildPlaylist(MediaEntity entity) {
        if (entity.getType() != MediaType.VIDEO) {
            throw MediaFailure.invalidFile("仅视频媒体支持 HLS 分段播放列表");
        }
        Path hlsDir = storage.derivedDir("hls").resolve(String.valueOf(entity.getId()));
        Path playlistPath = hlsDir.resolve("index.m3u8");
        if (Files.isRegularFile(playlistPath)) {
            try {
                return Files.readString(playlistPath, StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                // Regenerate below
            }
        }

        if (ffmpegAvailable && tryTranscodeWithFfmpeg(entity, hlsDir, playlistPath)) {
            try {
                return Files.readString(playlistPath, StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                // Fallback to Byte-Range HLS
            }
        }

        String playlist = buildByteRangePlaylist(entity);
        try {
            Files.createDirectories(hlsDir);
            Files.writeString(playlistPath, playlist, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // Return generated playlist even if cache write fails
        }
        return playlist;
    }

    public byte[] readHlsSegment(MediaEntity entity, String segmentName) {
        if (entity.getType() != MediaType.VIDEO) {
            throw MediaFailure.notFound();
        }
        if (segmentName == null || !SAFE_SEGMENT_NAME.matcher(segmentName).matches() || segmentName.contains("..")) {
            throw MediaFailure.invalidFile("非法的视频分片文件名");
        }
        Path hlsDir = storage.derivedDir("hls").resolve(String.valueOf(entity.getId())).normalize();
        Path target = hlsDir.resolve(segmentName).normalize();
        if (!target.startsWith(hlsDir) || !Files.isRegularFile(target)) {
            throw MediaFailure.notFound();
        }
        try {
            return Files.readAllBytes(target);
        } catch (IOException ex) {
            throw MediaFailure.storageFailure("读取 HLS 视频分片失败");
        }
    }

    private String buildByteRangePlaylist(MediaEntity entity) {
        Path source = storage.resolveSafePath(entity.getStorageKey());
        ParsedMp4 parsed = Mp4BoxParser.parse(source);
        long total = entity.getFileSize();
        long chunkSize = Math.max(256L, properties.getHlsSegmentBytes());
        int chunkCount = (int) Math.max(1L, (total + chunkSize - 1) / chunkSize);

        double totalDuration = parsed.durationSeconds() != null && parsed.durationSeconds() > 0
            ? parsed.durationSeconds()
            : Math.max(1.0, chunkCount * (double) properties.getHlsSegmentSeconds());
        double segDuration = Math.max(0.5, totalDuration / chunkCount);
        int targetDuration = (int) Math.ceil(segDuration);
        String contentUrl = properties.contentUrl(entity.getId());

        StringBuilder sb = new StringBuilder();
        sb.append("#EXTM3U\n");
        sb.append("#EXT-X-VERSION:4\n");
        sb.append("#EXT-X-TARGETDURATION:").append(targetDuration).append('\n');
        sb.append("#EXT-X-MEDIA-SEQUENCE:0\n");
        sb.append("#EXT-X-PLAYLIST-TYPE:VOD\n");
        sb.append("#EXT-X-MODE:").append(MODE_BYTE_RANGE).append('\n');

        long offset = 0;
        while (offset < total) {
            long len = Math.min(chunkSize, total - offset);
            sb.append(String.format("#EXTINF:%.3f,\n", segDuration));
            sb.append("#EXT-X-BYTERANGE:").append(len).append('@').append(offset).append('\n');
            sb.append(contentUrl).append('\n');
            offset += len;
        }
        sb.append("#EXT-X-ENDLIST\n");
        return sb.toString();
    }

    private boolean tryTranscodeWithFfmpeg(MediaEntity entity, Path hlsDir, Path playlistPath) {
        try {
            Files.createDirectories(hlsDir);
            Path sourcePath = storage.resolveSafePath(entity.getStorageKey());
            String segPattern = hlsDir.resolve("seg_%03d.ts").toString();
            List<String> cmd = List.of(
                properties.getFfmpegPath(),
                "-y",
                "-i", sourcePath.toString(),
                "-codec", "copy",
                "-start_number", "0",
                "-hls_time", String.valueOf(Math.max(1, properties.getHlsSegmentSeconds())),
                "-hls_list_size", "0",
                "-hls_segment_filename", segPattern,
                "-f", "hls",
                playlistPath.toString()
            );
            Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            boolean finished = process.waitFor(30, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0 && Files.isRegularFile(playlistPath);
        } catch (Exception ignored) {
            return false;
        }
    }

    static boolean probeFfmpeg(String ffmpegPath) {
        if (ffmpegPath == null || ffmpegPath.isBlank()) {
            return false;
        }
        try {
            Process p = new ProcessBuilder(ffmpegPath, "-version").redirectErrorStream(true).start();
            boolean ok = p.waitFor(3, TimeUnit.SECONDS);
            if (!ok) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0;
        } catch (Exception ignored) {
            return false;
        }
    }
}
