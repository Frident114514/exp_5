package edu.szu.moments.media.search;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 发布联合建议的多模态预算与超时配置（M03，第5周）。 */
@ConfigurationProperties(prefix = "moments.search.suggestion-media")
public class SuggestionMediaProperties {
    /** 单次最多提交的素材个数。 */
    private int maxMediaCount = 9;
    /** 最多送入模型的图片/关键帧张数。 */
    private int maxImageCount = 4;
    /** 图片最长边缩放上限（像素）。 */
    private int maxImageEdge = 512;
    /** 送入模型的所有图片 base64 解码后总字节预算。 */
    private long maxTotalImageBytes = 3L * 1024 * 1024;
    /** 是否启用视频关键帧抽取。 */
    private boolean videoFramesEnabled = true;
    /** 每个视频最多抽取的关键帧数。 */
    private int videoFrameCount = 2;
    /** 关键帧取样间隔（秒）。 */
    private int videoFrameIntervalSeconds = 2;
    /** 单个关键帧 FFmpeg 超时（毫秒）。 */
    private long videoFrameTimeoutMs = 3000L;
    /** 解码后图片像素上限，避免小体积高像素图占用过多内存（默认约 2000 万像素）。 */
    private long maxDecodedPixels = 20_000_000L;
    /** 发布联合建议的模型总等待预算（含多模态首次调用与不支持图像时的纯文字回退）。 */
    private long totalTimeoutMs = 15000L;
    /** 素材文件处理（读图/缩放/抽帧）并发上限；超出直接 429，不无界排队。 */
    private int maxConcurrentMediaProcessing = 2;

    public int getMaxMediaCount() { return maxMediaCount; }
    public void setMaxMediaCount(int maxMediaCount) { this.maxMediaCount = maxMediaCount; }
    public int getMaxImageCount() { return maxImageCount; }
    public void setMaxImageCount(int maxImageCount) { this.maxImageCount = maxImageCount; }
    public int getMaxImageEdge() { return maxImageEdge; }
    public void setMaxImageEdge(int maxImageEdge) { this.maxImageEdge = maxImageEdge; }
    public long getMaxTotalImageBytes() { return maxTotalImageBytes; }
    public void setMaxTotalImageBytes(long maxTotalImageBytes) { this.maxTotalImageBytes = maxTotalImageBytes; }
    public boolean isVideoFramesEnabled() { return videoFramesEnabled; }
    public void setVideoFramesEnabled(boolean videoFramesEnabled) { this.videoFramesEnabled = videoFramesEnabled; }
    public int getVideoFrameCount() { return videoFrameCount; }
    public void setVideoFrameCount(int videoFrameCount) { this.videoFrameCount = videoFrameCount; }
    public int getVideoFrameIntervalSeconds() { return videoFrameIntervalSeconds; }
    public void setVideoFrameIntervalSeconds(int videoFrameIntervalSeconds) { this.videoFrameIntervalSeconds = videoFrameIntervalSeconds; }
    public long getVideoFrameTimeoutMs() { return videoFrameTimeoutMs; }
    public void setVideoFrameTimeoutMs(long videoFrameTimeoutMs) { this.videoFrameTimeoutMs = videoFrameTimeoutMs; }
    public long getMaxDecodedPixels() { return maxDecodedPixels; }
    public void setMaxDecodedPixels(long maxDecodedPixels) { this.maxDecodedPixels = maxDecodedPixels; }
    public long getTotalTimeoutMs() { return totalTimeoutMs; }
    public void setTotalTimeoutMs(long totalTimeoutMs) { this.totalTimeoutMs = totalTimeoutMs; }
    public int getMaxConcurrentMediaProcessing() { return maxConcurrentMediaProcessing; }
    public void setMaxConcurrentMediaProcessing(int maxConcurrentMediaProcessing) { this.maxConcurrentMediaProcessing = maxConcurrentMediaProcessing; }
}
