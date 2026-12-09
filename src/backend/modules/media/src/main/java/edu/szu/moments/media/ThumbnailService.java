package edu.szu.moments.media;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import edu.szu.moments.media.MediaModels.ThumbnailResult;
import edu.szu.moments.media.Mp4BoxParser.ParsedMp4;
import edu.szu.moments.posts.PostModels.MediaType;
import org.springframework.stereotype.Component;

/**
 * 为已发布图片与视频按需生成并缓存可直接访问的封面图（.derived/thumbs/{id}.jpg）：
 * - 图片：ImageIO + Bicubic 等比缩略图，无法解码时安全回退原图；
 * - 视频：优先调用 FFmpeg 抽取真实视频首帧；若无 FFmpeg 或测试桩 MP4 无法解帧，则自动渲染带时长与分辨率标识的规范视频封面图并缓存，
 *   保证列表页无需下载完整视频即可拿到可直接使用的封面 URL。
 */
@Component
public class ThumbnailService {
    private static final int VIDEO_POSTER_WIDTH = 480;
    private static final int VIDEO_POSTER_HEIGHT = 270;

    private final MediaStorage storage;
    private final MediaProperties properties;
    private final boolean ffmpegAvailable;

    public ThumbnailService(MediaStorage storage, MediaProperties properties) {
        this.storage = storage;
        this.properties = properties;
        this.ffmpegAvailable = VideoStreamService.probeFfmpeg(properties.getFfmpegPath());
    }

    public void prewarmCover(MediaEntity entity) {
        if (entity == null) {
            return;
        }
        try {
            getOrGenerate(entity);
        } catch (Exception ignored) {
            // 封面预热失败不影响主上传/绑定事务
        }
    }

    public ThumbnailResult getOrGenerate(MediaEntity entity) {
        Path thumbPath = storage.derivedDir("thumbs").resolve(entity.getId() + ".jpg");
        if (Files.isRegularFile(thumbPath)) {
            try {
                return new ThumbnailResult("image/jpeg", Files.readAllBytes(thumbPath));
            } catch (IOException ignored) {
                // Fall through and regenerate
            }
        }
        if (entity.getType() == MediaType.VIDEO) {
            return generateVideoCover(entity, thumbPath);
        }
        if (entity.getType() != MediaType.IMAGE) {
            throw MediaFailure.invalidFile("不支持生成封面的媒体类型");
        }
        return generateImageThumbnail(entity, thumbPath);
    }

    private ThumbnailResult generateImageThumbnail(MediaEntity entity, Path thumbPath) {
        Path sourcePath = storage.resolveSafePath(entity.getStorageKey());
        try {
            BufferedImage source = ImageIO.read(sourcePath.toFile());
            if (source == null || source.getWidth() <= 0 || source.getHeight() <= 0) {
                return fallbackOriginal(entity);
            }
            int maxW = Math.max(64, properties.getThumbnailMaxWidth());
            int targetW = Math.min(maxW, source.getWidth());
            int targetH = Math.max(1, (int) Math.round((double) source.getHeight() * targetW / source.getWidth()));

            BufferedImage scaled = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB);
            Graphics2D g2d = scaled.createGraphics();
            try {
                g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2d.drawImage(source, 0, 0, targetW, targetH, null);
            } finally {
                g2d.dispose();
            }

            return writeJpegAndCache(scaled, thumbPath, entity);
        } catch (Exception ignored) {
            return fallbackOriginal(entity);
        }
    }

    private ThumbnailResult generateVideoCover(MediaEntity entity, Path thumbPath) {
        Path sourcePath = storage.resolveSafePath(entity.getStorageKey());
        if (ffmpegAvailable && tryExtractVideoFrame(sourcePath, thumbPath)) {
            try {
                return new ThumbnailResult("image/jpeg", Files.readAllBytes(thumbPath));
            } catch (IOException ignored) {
                // Fallback to rendered poster below
            }
        }

        ParsedMp4 parsed = Mp4BoxParser.parse(sourcePath);
        BufferedImage poster = renderVideoPoster(parsed);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(poster, "jpg", out)) {
                throw MediaFailure.storageFailure("生成视频封面失败");
            }
            byte[] jpegBytes = out.toByteArray();
            Files.createDirectories(thumbPath.getParent());
            Files.write(thumbPath, jpegBytes);
            return new ThumbnailResult("image/jpeg", jpegBytes);
        } catch (MediaFailure ex) {
            throw ex;
        } catch (Exception ex) {
            throw MediaFailure.storageFailure("生成视频封面失败");
        }
    }

    private boolean tryExtractVideoFrame(Path sourcePath, Path thumbPath) {
        try {
            Files.createDirectories(thumbPath.getParent());
            int maxW = Math.max(64, properties.getThumbnailMaxWidth());
            List<String> cmd = List.of(
                properties.getFfmpegPath(),
                "-y",
                "-ss", "00:00:00.5",
                "-i", sourcePath.toString(),
                "-vframes", "1",
                "-vf", "scale=min(" + maxW + "\\,iw):-2",
                thumbPath.toString()
            );
            Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            boolean finished = process.waitFor(10, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0 && Files.isRegularFile(thumbPath) && Files.size(thumbPath) > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private BufferedImage renderVideoPoster(ParsedMp4 parsed) {
        BufferedImage canvas = new BufferedImage(VIDEO_POSTER_WIDTH, VIDEO_POSTER_HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            g.setPaint(new GradientPaint(0, 0, new Color(18, 28, 45), VIDEO_POSTER_WIDTH, VIDEO_POSTER_HEIGHT, new Color(22, 91, 67)));
            g.fillRect(0, 0, VIDEO_POSTER_WIDTH, VIDEO_POSTER_HEIGHT);

            // 居中播放按钮圆环与三角
            int cx = VIDEO_POSTER_WIDTH / 2;
            int cy = VIDEO_POSTER_HEIGHT / 2 - 8;
            g.setColor(new Color(255, 255, 255, 38));
            g.fillOval(cx - 34, cy - 34, 68, 68);
            g.setColor(new Color(255, 255, 255, 190));
            g.setStroke(new BasicStroke(2f));
            g.drawOval(cx - 34, cy - 34, 68, 68);

            Polygon triangle = new Polygon(
                new int[] {cx - 10, cx - 10, cx + 18},
                new int[] {cy - 15, cy + 15, cy},
                3
            );
            g.setColor(Color.WHITE);
            g.fillPolygon(triangle);

            // 底部显示分辨率与时长角标
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
            String durationLabel = parsed.durationSeconds() != null
                ? String.format("%.1fs", parsed.durationSeconds())
                : "VIDEO";
            String resLabel = (parsed.width() != null && parsed.height() != null)
                ? parsed.width() + "x" + parsed.height() + "  ·  " + durationLabel
                : "MP4  ·  " + durationLabel;
            g.setColor(new Color(226, 232, 240));
            int textWidth = g.getFontMetrics().stringWidth(resLabel);
            g.drawString(resLabel, Math.max(16, (VIDEO_POSTER_WIDTH - textWidth) / 2), VIDEO_POSTER_HEIGHT - 24);
        } finally {
            g.dispose();
        }
        return canvas;
    }

    private ThumbnailResult writeJpegAndCache(BufferedImage scaled, Path thumbPath, MediaEntity entity) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(scaled, "jpg", out)) {
            return fallbackOriginal(entity);
        }
        byte[] jpegBytes = out.toByteArray();
        Files.createDirectories(thumbPath.getParent());
        Files.write(thumbPath, jpegBytes);
        return new ThumbnailResult("image/jpeg", jpegBytes);
    }

    private ThumbnailResult fallbackOriginal(MediaEntity entity) {
        byte[] original = storage.readRange(entity.getStorageKey(), 0, entity.getFileSize());
        return new ThumbnailResult(entity.getMimeType(), original);
    }
}
