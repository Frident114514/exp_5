package edu.szu.moments.media.postcard;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 记忆明信片服务端配置：背景图库、生成并发/超时、字数预算。 */
@ConfigurationProperties(prefix = "moments.postcard")
public class PostcardProperties {
    /** 审核后的深圳大学背景图库（同源相对路径），生成时按周稳定挑选其一。 */
    private List<String> backgroundImages = List.of(
        "/api/v1/media/postcard/backgrounds/szu-gate.jpg",
        "/api/v1/media/postcard/backgrounds/szu-lake.jpg",
        "/api/v1/media/postcard/backgrounds/szu-library.jpg"
    );
    /** 生成任务并发上限：超过时返回“稍后再试”，不无限排队。 */
    private int maxConcurrentGenerations = 2;
    /** 单个生成任务的模型等待预算（毫秒）。 */
    private long generationTimeoutMs = 12000L;
    /** 标题最大字符数。 */
    private int titleMaxChars = 12;
    /** 正文最小/最大字符数。 */
    private int bodyMinChars = 60;
    private int bodyMaxChars = 100;
    /** 常用标签上限。 */
    private int maxTags = 3;

    public List<String> getBackgroundImages() { return backgroundImages; }
    public void setBackgroundImages(List<String> backgroundImages) { this.backgroundImages = backgroundImages; }
    public int getMaxConcurrentGenerations() { return maxConcurrentGenerations; }
    public void setMaxConcurrentGenerations(int maxConcurrentGenerations) { this.maxConcurrentGenerations = maxConcurrentGenerations; }
    public long getGenerationTimeoutMs() { return generationTimeoutMs; }
    public void setGenerationTimeoutMs(long generationTimeoutMs) { this.generationTimeoutMs = generationTimeoutMs; }
    public int getTitleMaxChars() { return titleMaxChars; }
    public void setTitleMaxChars(int titleMaxChars) { this.titleMaxChars = titleMaxChars; }
    public int getBodyMinChars() { return bodyMinChars; }
    public void setBodyMinChars(int bodyMinChars) { this.bodyMinChars = bodyMinChars; }
    public int getBodyMaxChars() { return bodyMaxChars; }
    public void setBodyMaxChars(int bodyMaxChars) { this.bodyMaxChars = bodyMaxChars; }
    public int getMaxTags() { return maxTags; }
    public void setMaxTags(int maxTags) { this.maxTags = maxTags; }
}
