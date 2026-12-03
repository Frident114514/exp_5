package edu.szu.moments.media;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import edu.szu.moments.media.MediaModels.ThumbnailResult;
import edu.szu.moments.posts.PostModels.MediaType;
import org.springframework.stereotype.Component;

/**
 * 为已发布图片按需生成并缓存高清等比缩略图（Java 标准库 ImageIO + Bicubic 插值）。
 * 若图片格式（如 WebP 或最小测试桩图）无法被标准 ImageIO 解码，则优雅回退返回原图。
 */
@Component
public class ThumbnailService {
    private final MediaStorage storage;
    private final MediaProperties properties;

    public ThumbnailService(MediaStorage storage, MediaProperties properties) {
        this.storage = storage;
        this.properties = properties;
    }

    public ThumbnailResult getOrGenerate(MediaEntity entity) {
        if (entity.getType() != MediaType.IMAGE) {
            throw MediaFailure.invalidFile("仅图片媒体支持缩略图生成");
        }
        Path thumbPath = storage.derivedDir("thumbs").resolve(entity.getId() + ".jpg");
        if (Files.isRegularFile(thumbPath)) {
            try {
                return new ThumbnailResult("image/jpeg", Files.readAllBytes(thumbPath));
            } catch (IOException ignored) {
                // Fall through and regenerate
            }
        }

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

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(scaled, "jpg", out)) {
                return fallbackOriginal(entity);
            }
            byte[] jpegBytes = out.toByteArray();
            Files.createDirectories(thumbPath.getParent());
            Files.write(thumbPath, jpegBytes);
            return new ThumbnailResult("image/jpeg", jpegBytes);
        } catch (Exception ignored) {
            return fallbackOriginal(entity);
        }
    }

    private ThumbnailResult fallbackOriginal(MediaEntity entity) {
        byte[] original = storage.readRange(entity.getStorageKey(), 0, entity.getFileSize());
        return new ThumbnailResult(entity.getMimeType(), original);
    }
}
