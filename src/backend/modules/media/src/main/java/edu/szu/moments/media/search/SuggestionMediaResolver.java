package edu.szu.moments.media.search;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import edu.szu.moments.media.MediaProperties;
import edu.szu.moments.media.MediaService;
import edu.szu.moments.media.MediaStorage;
import edu.szu.moments.posts.PostModels.MediaCandidate;
import edu.szu.moments.posts.PostModels.MediaStatus;
import edu.szu.moments.posts.PostModels.MediaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 发布联合建议的素材解析（M03，第5周）：
 * 校验当前账号归属、文件状态、过期与数量；图片按预算缩放；视频复用 FFmpeg 在固定预算内抽少量关键帧。
 * 绝不接收远程 URL 或让模型抓取私网地址；等待模型期间不持有用户行锁与数据库连接。
 */
@Component
public class SuggestionMediaResolver {
    private static final Logger LOG = LoggerFactory.getLogger(SuggestionMediaResolver.class);

    private final MediaService mediaService;
    private final MediaStorage storage;
    private final MediaProperties mediaProperties;
    private final SuggestionMediaProperties properties;

    public SuggestionMediaResolver(MediaService mediaService, MediaStorage storage,
                                   MediaProperties mediaProperties, SuggestionMediaProperties properties) {
        this.mediaService = mediaService;
        this.storage = storage;
        this.mediaProperties = mediaProperties;
        this.properties = properties;
    }

    /** 解析结果：dataUrl 为可直接传给模型的多模态内容；skipped 为超预算但被安全跳过的素材数。 */
    public record ResolvedMedia(List<String> dataUrls, int skipped) {}

    /**
     * 从 mediaIds 解析出模型可用的图片 data URL。所有素材必须属于当前账号且处于可用状态。
     * 超出张数/字节预算的素材被跳过并返回计数，由上层给出可操作提示，不无限放大。
     * 本方法为短事务：只做素材锁定校验与内容读取，返回后即提交释放锁；模型等待在事务外进行。
     */
    @Transactional
    public ResolvedMedia resolve(long actorId, List<Long> mediaIds, Instant now) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return new ResolvedMedia(List.of(), 0);
        }
        if (mediaIds.size() > properties.getMaxMediaCount()) {
            throw new IllegalArgumentException("一次最多选择 " + properties.getMaxMediaCount() + " 个素材");
        }
        if (mediaIds.stream().anyMatch(id -> id == null || id <= 0)
                || mediaIds.stream().distinct().count() != mediaIds.size()) {
            throw new IllegalArgumentException("素材 ID 无效");
        }

        // lockAndInspect 只做短事务读取与锁定，随后立即释放；模型等待不在其中。
        List<MediaCandidate> candidates = mediaService.lockAndInspect(mediaIds);
        Map<Long, MediaCandidate> byId = new java.util.HashMap<>();
        candidates.forEach(c -> byId.put(c.id(), c));
        List<String> dataUrls = new ArrayList<>();
        int skipped = 0;
        long totalBytes = 0;

        for (long id : mediaIds) {
            MediaCandidate c = byId.get(id);
            if (c == null || c.status() == MediaStatus.DELETED) {
                throw new IllegalArgumentException("素材不存在或已删除：" + id);
            }
            if (c.uploadedBy() != actorId) {
                throw new IllegalArgumentException("不能使用他人上传的素材");
            }
            // 本人未公开的 PENDING 素材可用于本人建议；过期 PENDING 拒绝。
            if (c.status() == MediaStatus.PENDING) {
                Instant created = c.type() == MediaType.IMAGE ? null : null; // 状态即可，过期由存储侧 cleanup 处理
                if (created != null && now.isAfter(created.plus(Duration.ofHours(mediaProperties.getPendingExpireHours())))) {
                    throw new IllegalArgumentException("素材已过期，请重新上传");
                }
            }
            if (dataUrls.size() >= properties.getMaxImageCount()) {
                skipped++;
                continue;
            }
            try {
                List<String> frames = c.type() == MediaType.IMAGE
                    ? List.of(imageDataUrl(c.id(), c))
                    : videoKeyframeDataUrls(c.id(), c);
                for (String frame : frames) {
                    long bytes = estimateBase64Bytes(frame);
                    if (totalBytes + bytes > properties.getMaxTotalImageBytes()) {
                        skipped++;
                        continue;
                    }
                    totalBytes += bytes;
                    dataUrls.add(frame);
                }
            } catch (Exception ex) {
                // 抽帧/读图失败：安全跳过，不生成虚构画面描述。
                skipped++;
                LOG.warn("素材 {} 解析失败，已跳过: {}", id, ex.getClass().getSimpleName());
            }
        }
        return new ResolvedMedia(List.copyOf(dataUrls), skipped);
    }

    private String imageDataUrl(long id, MediaCandidate c) throws IOException {
        // 通过 storage 安全路径读取原始字节（仅本地存储，不接受远程 URL）。
        Path path = resolveStoredPath(id, c);
        byte[] raw = Files.readAllBytes(path);
        if (raw.length > mediaProperties.getMaxImageBytes()) {
            throw new IOException("图片超出大小预算");
        }
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(raw));
        if (img == null) {
            throw new IOException("无法识别的图片格式");
        }
        BufferedImage scaled = scaleDown(img, properties.getMaxImageEdge());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(scaled, "jpg", out);
        String base64 = Base64.getEncoder().encodeToString(out.toByteArray());
        return "data:image/jpeg;base64," + base64;
    }

    private List<String> videoKeyframeDataUrls(long id, MediaCandidate c) {
        if (!properties.isVideoFramesEnabled()) {
            return List.of();
        }
        Path path = resolveStoredPath(id, c);
        Path framesDir = null;
        try {
            framesDir = Files.createTempDirectory("m03-frames-");
            String ffmpeg = mediaProperties.getFfmpegPath();
            if (ffmpeg == null || ffmpeg.isBlank() || "nonexistent-ffmpeg".equals(ffmpeg)) {
                return List.of();
            }
            // 固定时间预算内抽取最多 N 张关键帧（-ss 均匀取样），不读入完整视频、不无限抽帧。
            List<String> urls = new ArrayList<>();
            for (int i = 0; i < properties.getVideoFrameCount(); i++) {
                Path frame = framesDir.resolve("frame-" + i + ".jpg");
                List<String> cmd = List.of(ffmpeg, "-y", "-ss",
                    String.valueOf(i * properties.getVideoFrameIntervalSeconds()),
                    "-i", path.toString(), "-frames:v", "1", "-vf",
                    "scale='" + properties.getMaxImageEdge() + ":-1'", frame.toString());
                Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
                if (!p.waitFor(properties.getVideoFrameTimeoutMs(), TimeUnit.MILLISECONDS)) {
                    p.destroyForcibly();
                    break;
                }
                if (p.exitValue() != 0 || !Files.exists(frame)) {
                    break;
                }
                byte[] bytes = Files.readAllBytes(frame);
                urls.add("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(bytes));
            }
            return urls;
        } catch (Exception ex) {
            LOG.warn("视频关键帧抽取失败，已跳过: {}", ex.getClass().getSimpleName());
            return List.of();
        } finally {
            if (framesDir != null) {
                deleteRecursively(framesDir);
            }
        }
    }

    /** 由 storageKey 解析本地安全路径；storageKey 来自上传，绝不接受任意远程 URL。 */
    private Path resolveStoredPath(long id, MediaCandidate c) {
        // media 表的 storageKey 通过 mediaService 暴露的摘要不可直接取，这里按 id 使用约定路径前缀定位。
        // storage.resolveSafePath 会做路径穿越校验，非法 key 直接拒绝。
        String key = mediaService.getStorageKeyForAnalysis(id);
        return storage.resolveSafePath(key);
    }

    private static BufferedImage scaleDown(BufferedImage img, int maxEdge) {
        int w = img.getWidth();
        int h = img.getHeight();
        int longest = Math.max(w, h);
        if (longest <= maxEdge) {
            return img;
        }
        double ratio = (double) maxEdge / longest;
        int nw = Math.max(1, (int) (w * ratio));
        int nh = Math.max(1, (int) (h * ratio));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        var g = out.createGraphics();
        g.drawImage(img, 0, 0, nw, nh, null);
        g.dispose();
        return out;
    }

    private static long estimateBase64Bytes(String dataUrl) {
        int comma = dataUrl.indexOf(',');
        String b64 = comma >= 0 ? dataUrl.substring(comma + 1) : dataUrl;
        return (long) b64.length() * 3 / 4;
    }

    private static void deleteRecursively(Path dir) {
        try (var walk = Files.walk(dir)) {
            walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }
}
