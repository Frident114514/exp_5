package edu.szu.moments.media.search;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 站内自然语言搜索、大模型回退与热搜配置属性。
 * 所有模型密钥仅允许从服务端环境变量注入（如 MOMENTS_LLM_API_KEY），严禁放入前端或代码仓库。
 */
@ConfigurationProperties(prefix = "moments.search")
public class SearchProperties {
    private boolean llmEnabled = true;
    private String llmBaseUrl = "";
    private String llmApiKey = "";
    private String llmModel = "glm-5.3-flash";
    /** 模型总等待预算：15 秒；超过后只走一次真实关键词检索，不无限等待。 */
    private long llmTimeoutMs = 15000L;
    /** 全部模型业务共享的在途 HTTP 上限；超额立即返回，不排队。 */
    private int llmMaxConcurrent = 4;
    private int llmDailyGlobalQuota = 200;
    private int llmDailyUserQuota = 20;

    private int hotWindowDays = 7;
    private int hotTopLimit = 10;
    private int hotMaxTermsPerUserPerDay = 30;

    public boolean isLlmEnabled() { return llmEnabled; }
    public void setLlmEnabled(boolean llmEnabled) { this.llmEnabled = llmEnabled; }

    public String getLlmBaseUrl() { return llmBaseUrl; }
    public void setLlmBaseUrl(String llmBaseUrl) { this.llmBaseUrl = llmBaseUrl; }

    public String getLlmApiKey() { return llmApiKey; }
    public void setLlmApiKey(String llmApiKey) { this.llmApiKey = llmApiKey; }

    public String getLlmModel() { return llmModel; }
    public void setLlmModel(String llmModel) { this.llmModel = llmModel; }

    public long getLlmTimeoutMs() { return llmTimeoutMs; }
    public void setLlmTimeoutMs(long llmTimeoutMs) { this.llmTimeoutMs = llmTimeoutMs; }

    public int getLlmMaxConcurrent() { return llmMaxConcurrent; }
    public void setLlmMaxConcurrent(int value) { this.llmMaxConcurrent = value; }

    public int getLlmDailyGlobalQuota() { return llmDailyGlobalQuota; }
    public void setLlmDailyGlobalQuota(int llmDailyGlobalQuota) { this.llmDailyGlobalQuota = llmDailyGlobalQuota; }

    public int getLlmDailyUserQuota() { return llmDailyUserQuota; }
    public void setLlmDailyUserQuota(int llmDailyUserQuota) { this.llmDailyUserQuota = llmDailyUserQuota; }

    public int getHotWindowDays() { return hotWindowDays; }
    public void setHotWindowDays(int hotWindowDays) { this.hotWindowDays = hotWindowDays; }

    public int getHotTopLimit() { return hotTopLimit; }
    public void setHotTopLimit(int hotTopLimit) { this.hotTopLimit = hotTopLimit; }

    public int getHotMaxTermsPerUserPerDay() { return hotMaxTermsPerUserPerDay; }
    public void setHotMaxTermsPerUserPerDay(int hotMaxTermsPerUserPerDay) { this.hotMaxTermsPerUserPerDay = hotMaxTermsPerUserPerDay; }
}
