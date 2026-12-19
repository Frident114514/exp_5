package edu.szu.moments.media.search;

import java.awt.Color;
import java.awt.Graphics2D;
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
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import edu.szu.moments.media.MediaFailure;
import edu.szu.moments.media.MediaModels.MediaAnalysisCandidate;
import edu.szu.moments.media.MediaProperties;
import edu.szu.moments.media.MediaService;
import edu.szu.moments.media.MediaStorage;
import edu.szu.moments.posts.PostModels.MediaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 发布联合建议的素材解析（M03，第5周整改）：
 * 1. 数据库只做短事务校验（归属/状态/过期/数量），返回后事务即结束；
 * 2. 图片读取缩放、视频 FFmpeg 抽帧全部在事务外执行，不持有数据库连接或行锁；
 * 3. 文件处理有明确并发上限，已满时直接 429 有界拒绝，不排队、不阻塞；
 * 4. 绝不接收远程 URL 或让模型抓取私网地址。
 */
@Component
public class SuggestionMediaResolver {
    private static final Logger LOG = LoggerFactory.getLogger(SuggestionMediaResolver.class);

    /** 不设请求级预算（测试或不经发布建议入口的调用）。 */
    public static final long NO_DEADLINE = Long.MAX_VALUE;

    private final MediaService mediaService;
    private final MediaStorage storage;
    private final MediaProperties mediaProperties;
    private final SuggestionMediaProperties properties;
    private final Semaphore processingSlots;

    public SuggestionMediaResolver(MediaService mediaService, MediaStorage storage,
                                   MediaProperties mediaProperties, SuggestionMediaProperties properties) {
        this.mediaService = mediaService;
        this.storage = storage;
        this.mediaProperties = mediaProperties;
        this.properties = properties;
        this.processingSlots = new Semaphore(Math.max(1, properties.getMaxConcurrentMediaProcessing()), true);
    }

    /** 解析结果：dataUrl 为可直接传给模型的多模态内容；skipped 为超预算跳过数，failed 为解析失败数。 */
    public record ResolvedMedia(List<String> dataUrls, int skipped, int failed) {}

    /**
     * 从 mediaIds 解析出模型可用的图片 data URL。所有素材必须属于当前账号且处于可用/未过期状态。
     * 超出张数/字节预算的素材被跳过并返回计数，由上层给出可操作提示，不无限放大。
     * 本方法本身不开启事务：先由 MediaService 的短事务完成校验，再在事务外做文件处理。
     */
    public ResolvedMedia resolve(long actorId, List<Long> mediaIds) {
        return resolve(actorId, mediaIds, NO_DEADLINE);
    }

    /**
     * 带请求级 deadline（System.nanoTime 基准）：读图/抽帧与模型调用共用同一个预算，
     * 素材阶段耗尽预算后剩余素材直接跳过，不继续叠加文件处理时间。
     */
    public ResolvedMedia resolve(long actorId, List<Long> mediaIds, long deadlineNanos) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return new ResolvedMedia(List.of(), 0, 0);
        }
        if (mediaIds.size() > properties.getMaxMediaCount()) {
            throw new IllegalArgumentException("一次最多选择 " + properties.getMaxMediaCount() + " 个素材");
        }
        if (mediaIds.stream().anyMatch(id -> id == null || id <= 0)
                || mediaIds.stream().distinct().count() != mediaIds.size()) {
            throw new IllegalArgumentException("素材 ID 无效");
        }

        // 短事务：只查询数据库元数据并校验归属/状态/过期，方法返回后事务与连接立即释放。
        List<MediaAnalysisCandidate> candidates = mediaService.inspectForSuggestion(actorId, mediaIds);
        Map<Long, MediaAnalysisCandidate> byId = new HashMap<>();
        candidates.forEach(c -> byId.put(c.id(), c));

        if (!processingSlots.tryAcquire()) {
            throw MediaFailure.tooManyRequests("素材处理繁忙，请稍后重试");
        }
        try {
            List<String> dataUrls = new ArrayList<>();
            int skipped = 0;
            int failed = 0;
            long totalBytes = 0;

            for (long id : mediaIds) {
                if (remainingMs(deadlineNanos) <= 0) {
                    // 素材阶段已用完请求总预算：不再启动新的读图/抽帧，剩余素材计为超预算跳过。
                    skipped++;
                    continue;
                }
                MediaAnalysisCandidate c = byId.get(id);
                if (c == null) {
                    // 校验阶段应已拦截；防御性处理，避免静默漏素材。
                    throw new IllegalArgumentException("素材不存在或已删除：" + id);
                }
                if (dataUrls.size() >= properties.getMaxImageCount()) {
                    skipped++;
                    continue;
                }
                boolean overBudget = false;
                boolean parseFailed = false;
                try {
                    List<String> frames = c.type() == MediaType.IMAGE
                        ? List.of(imageDataUrl(c))
                        : videoKeyframeDataUrls(c, deadlineNanos);
                    if (frames.isEmpty()) {
                        // 视频抽帧被禁用、ffmpeg 不可用、视频损坏或超时：该素材实际没被分析，
                        // 必须计入 failed，不能让它无声消失、把纯文字建议说成已分析画面。
                        parseFailed = true;
                        LOG.warn("素材 {} 未产出任何可分析画面，已计为解析失败", id);
                    }
                    for (String frame : frames) {
                        // 视频可能一素材多帧，帧循环内同样受 maxImageCount 约束。
                        if (dataUrls.size() >= properties.getMaxImageCount()) {
                            overBudget = true;
                            continue;
                        }
                        long bytes = estimateBase64Bytes(frame);
                        if (totalBytes + bytes > properties.getMaxTotalImageBytes()) {
                            overBudget = true;
                            continue;
                        }
                        totalBytes += bytes;
                        dataUrls.add(frame);
                    }
                } catch (Exception ex) {
                    // 抽帧/读图失败：安全跳过，不生成虚构画面描述。
                    parseFailed = true;
                    LOG.warn("素材 {} 解析失败，已跳过: {}", id, ex.getClass().getSimpleName());
                }
                if (overBudget) {
                    skipped++;
                }
                if (parseFailed) {
                    failed++;
                }
            }
            return new ResolvedMedia(List.copyOf(dataUrls), skipped, failed);
        } finally {
            processingSlots.release();
        }
    }

    private String imageDataUrl(MediaAnalysisCandidate c) throws IOException {
        // 通过 storage 安全路径读取原始字节（仅本地存储，不接受远程 URL）。
        Path path = resolveStoredPath(c);
        byte[] raw = Files.readAllBytes(path);
        if (raw.length > mediaProperties.getMaxImageBytes()) {
            throw new IOException("图片超出大小预算");
        }
        BufferedImage img = decodeWithPixelBudget(raw);
        if (img == null) {
            throw new IOException("无法识别的图片格式");
        }
        // 透明 PNG（ARGB/Indexed）先合成白底 RGB，避免 JPEG 编码器因 alpha 通道失败或产出 0 字节。
        BufferedImage rgb = flattenToRgb(img);
        BufferedImage scaled = scaleDown(rgb, properties.getMaxImageEdge());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        boolean written = ImageIO.write(scaled, "jpg", out);
        if (!written || out.size() == 0) {
            throw new IOException("图片编码失败");
        }
        String base64 = Base64.getEncoder().encodeToString(out.toByteArray());
        return "data:image/jpeg;base64," + base64;
    }

    /**
     * 先用 ImageReader 读头部宽高并校验像素预算，通过后才解码像素；
     * 避免「体积很小但尺寸巨大」的图片在校验前就占用数百 MB 内存。
     */
    private BufferedImage decodeWithPixelBudget(byte[] raw) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(raw))) {
            if (in == null) {
                return null;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels > Math.max(1L, properties.getMaxDecodedPixels())) {
                    throw new IOException("图片像素超出解码预算");
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }

    /** 合成到不透明白底 RGB：清掉透明通道，小图直接缩放也不会因 ARGB JPEG 写入失败。 */
    private static BufferedImage flattenToRgb(BufferedImage img) {
        BufferedImage rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rgb.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
            g.drawImage(img, 0, 0, null);
        } finally {
            g.dispose();
        }
        return rgb;
    }

    /** 抽帧与素材循环共用的请求级剩余预算；NO_DEADLINE 表示不受请求预算约束。 */
    static long remainingMs(long deadlineNanos) {
        if (deadlineNanos == NO_DEADLINE) {
            return Long.MAX_VALUE;
        }
        long nanos = deadlineNanos - System.nanoTime();
        return nanos <= 0 ? 0 : nanos / 1_000_000L;
    }

    /** protected 便于在测试中注入确定性的「慢抽帧」，验证连续抽帧不会突破请求总预算。 */
    protected List<String> videoKeyframeDataUrls(MediaAnalysisCandidate c, long deadlineNanos) {
        if (!properties.isVideoFramesEnabled() || remainingMs(deadlineNanos) <= 0) {
            return List.of();
        }
        Path path = resolveStoredPath(c);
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
                long remaining = remainingMs(deadlineNanos);
                if (remaining <= 0) {
                    break;
                }
                long frameTimeoutMs = Math.min(Math.max(1L, properties.getVideoFrameTimeoutMs()), remaining);
                Path frame = framesDir.resolve("frame-" + i + ".jpg");
                List<String> cmd = List.of(ffmpeg, "-nostdin", "-loglevel", "error", "-y", "-ss",
                    String.valueOf(i * properties.getVideoFrameIntervalSeconds()),
                    "-i", path.toString(), "-frames:v", "1", "-vf",
                    "scale='" + properties.getMaxImageEdge() + ":-1'", frame.toString());
                Process p = new ProcessBuilder(cmd)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                if (!p.waitFor(frameTimeoutMs, TimeUnit.MILLISECONDS)) {
                    p.destroyForcibly();
                    // 等待句柄释放后才能删除 Windows 上仍被 FFmpeg 占用的临时文件。
                    p.waitFor(500, TimeUnit.MILLISECONDS);
                    break;
                }
                if (p.exitValue() != 0 || !Files.exists(frame)) {
                    break;
                }
                byte[] bytes = Files.readAllBytes(frame);
                // FFmpeg 可能返回 0 但输出空文件/超大文件：不能把 0 字节 data URL 交给模型。
                if (bytes.length == 0 || bytes.length > mediaProperties.getMaxImageBytes()) {
                    break;
                }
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

    /** storageKey 来自数据库记录，绝不接受任意远程 URL；resolveSafePath 做路径穿越校验。 */
    private Path resolveStoredPath(MediaAnalysisCandidate c) {
        return storage.resolveSafePath(c.storageKey());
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
