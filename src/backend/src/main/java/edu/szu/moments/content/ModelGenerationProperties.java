package edu.szu.moments.content;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ModelGenerationProperties {
    private final String baseUrl;
    private final String model;
    private final String apiKey;
    private final long timeoutMs;

    public ModelGenerationProperties(
            @Value("${moments.model.base-url:}") String baseUrl,
            @Value("${moments.model.name:}") String model,
            @Value("${moments.model.api-key:}") String apiKey,
            @Value("${moments.model.timeout-ms:10000}") long timeoutMs) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.strip();
        this.model = model == null ? "" : model.strip();
        this.apiKey = apiKey == null ? "" : apiKey.strip();
        this.timeoutMs = Math.max(500, Math.min(timeoutMs, 30000));
    }

    public String baseUrl() { return baseUrl; }
    public String model() { return model; }
    public String apiKey() { return apiKey; }
    public long timeoutMs() { return timeoutMs; }
    public boolean configured() { return !baseUrl.isBlank() && !model.isBlank(); }
}
