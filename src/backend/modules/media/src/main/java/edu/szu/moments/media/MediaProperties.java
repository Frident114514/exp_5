package edu.szu.moments.media;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "moments.media")
public class MediaProperties {
    /** 本地媒体文件存储目录，可通过环境变量 MOMENTS_MEDIA_DIR 或 moments.media.storage-dir 注入 */
    private String storageDir = "./data/media-storage";

    /** 单张图片大小上限：10 MB */
    private long maxImageBytes = 10L * 1024 * 1024;

    /** 单个 MP4 视频大小上限：50 MB（遵循 specs/proposal.md 与 specs/contracts/api.md） */
    private long maxVideoBytes = 50L * 1024 * 1024;

    /** 未绑定或解绑后 PENDING 媒体的保留时长（默认 24 小时） */
    private long pendingExpireHours = 24L;

    /** 媒体内容读取路径前缀 */
    private String contentBasePath = "/api/v1/media";

    /** 是否启用定时清理任务 */
    private boolean cleanupEnabled = true;

    /** 图片缩略图最大宽度（像素） */
    private int thumbnailMaxWidth = 480;

    /** 纯 Java Byte-Range HLS 每个分片的默认字节数（512 KB） */
    private int hlsSegmentBytes = 512 * 1024;

    /** FFmpeg 转码 HLS 每个分片的时长（秒） */
    private int hlsSegmentSeconds = 4;

    /** 可选 FFmpeg 可执行文件路径，不可用时自动降级为纯 Java Byte-Range HLS */
    private String ffmpegPath = "ffmpeg";

    /** 分片上传单个分片大小上限（默认 10 MB） */
    private long multipartMaxPartBytes = 10L * 1024 * 1024;

    /** 单次分片上传会话最大允许分片数 */
    private int multipartMaxParts = 100;

    public String getStorageDir() { return storageDir; }
    public void setStorageDir(String storageDir) { this.storageDir = storageDir; }

    public long getMaxImageBytes() { return maxImageBytes; }
    public void setMaxImageBytes(long maxImageBytes) { this.maxImageBytes = maxImageBytes; }

    public long getMaxVideoBytes() { return maxVideoBytes; }
    public void setMaxVideoBytes(long maxVideoBytes) { this.maxVideoBytes = maxVideoBytes; }

    public long getPendingExpireHours() { return pendingExpireHours; }
    public void setPendingExpireHours(long pendingExpireHours) { this.pendingExpireHours = pendingExpireHours; }

    public String getContentBasePath() { return contentBasePath; }
    public void setContentBasePath(String contentBasePath) { this.contentBasePath = contentBasePath; }

    public boolean isCleanupEnabled() { return cleanupEnabled; }
    public void setCleanupEnabled(boolean cleanupEnabled) { this.cleanupEnabled = cleanupEnabled; }

    public int getThumbnailMaxWidth() { return thumbnailMaxWidth; }
    public void setThumbnailMaxWidth(int thumbnailMaxWidth) { this.thumbnailMaxWidth = thumbnailMaxWidth; }

    public int getHlsSegmentBytes() { return hlsSegmentBytes; }
    public void setHlsSegmentBytes(int hlsSegmentBytes) { this.hlsSegmentBytes = hlsSegmentBytes; }

    public int getHlsSegmentSeconds() { return hlsSegmentSeconds; }
    public void setHlsSegmentSeconds(int hlsSegmentSeconds) { this.hlsSegmentSeconds = hlsSegmentSeconds; }

    public String getFfmpegPath() { return ffmpegPath; }
    public void setFfmpegPath(String ffmpegPath) { this.ffmpegPath = ffmpegPath; }

    public long getMultipartMaxPartBytes() { return multipartMaxPartBytes; }
    public void setMultipartMaxPartBytes(long multipartMaxPartBytes) { this.multipartMaxPartBytes = multipartMaxPartBytes; }

    public int getMultipartMaxParts() { return multipartMaxParts; }
    public void setMultipartMaxParts(int multipartMaxParts) { this.multipartMaxParts = multipartMaxParts; }

    public String contentBasePrefix() {
        return contentBasePath.endsWith("/")
            ? contentBasePath.substring(0, contentBasePath.length() - 1)
            : contentBasePath;
    }

    public String contentUrl(long mediaId) {
        return contentBasePrefix() + "/" + mediaId + "/content";
    }

    public String thumbnailUrl(long mediaId) {
        return contentBasePrefix() + "/" + mediaId + "/thumbnail";
    }

    public String coverUrl(long mediaId) {
        return contentBasePrefix() + "/" + mediaId + "/cover";
    }

    public String hlsUrl(long mediaId) {
        return contentBasePrefix() + "/" + mediaId + "/hls/index.m3u8";
    }
}
