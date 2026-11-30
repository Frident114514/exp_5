package edu.szu.moments.content;

import static edu.szu.moments.content.ContentModels.GeneratedContent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.szu.moments.api.ApiFailure;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;

@Service
public class ModelGenerationService implements ModelGenerationPort {
    private final ObjectMapper mapper;
    private final ModelGenerationProperties properties;
    private final HttpClient client;

    public ModelGenerationService(ObjectMapper mapper, ModelGenerationProperties properties) {
        this.mapper = mapper;
        this.properties = properties;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.timeoutMs()))
                .build();
    }

    @Override
    public GeneratedContent generate(String text) {
        String input = normalizeInput(text);
        if (!properties.configured()) {
            throw unavailable("未配置模型服务");
        }
        try {
            var payload = mapper.createObjectNode();
            payload.put("model", properties.model());
            payload.put("temperature", 0.2);
            payload.putObject("response_format").put("type", "json_object");
            var messages = payload.putArray("messages");
            messages.addObject().put("role", "system").put("content",
                    "你是中文内容助手。只返回 JSON 对象，字段为 tags 和 summary。"
                            + "tags 是 0 到 5 个不重复的中文短标签，每项 1 到 20 字；"
                            + "summary 是不超过 120 字的客观摘要，不添加原文没有的事实。");
            messages.addObject().put("role", "user").put("content", input);

            HttpRequest.Builder request = HttpRequest.newBuilder(endpoint())
                    .timeout(Duration.ofMillis(properties.timeoutMs()))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload)));
            if (!properties.apiKey().isBlank()) {
                request.header("Authorization", "Bearer " + properties.apiKey());
            }
            HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw unavailable("模型服务返回 HTTP " + response.statusCode());
            }
            return validate(parseContent(response.body()));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable("模型请求已中断");
        } catch (ApiFailure failure) {
            throw failure;
        } catch (Exception failure) {
            throw unavailable("模型服务超时或不可用");
        }
    }

    private URI endpoint() {
        String base = properties.baseUrl().replaceAll("/+$", "");
        return URI.create(base.endsWith("/chat/completions") ? base : base + "/chat/completions");
    }

    private String parseContent(String responseBody) throws Exception {
        JsonNode root = mapper.readTree(responseBody);
        JsonNode content = root.path("choices").path(0).path("message").path("content");
        if (!content.isTextual()) throw unavailable("模型响应缺少 content");
        return content.textValue();
    }

    private GeneratedContent validate(String content) throws Exception {
        JsonNode root = mapper.readTree(content);
        JsonNode tagsNode = root.get("tags");
        JsonNode summaryNode = root.get("summary");
        if (tagsNode == null || !tagsNode.isArray() || !summaryNode.isTextual()) {
            throw unavailable("模型响应字段不完整");
        }
        if (tagsNode.size() > 5) {
            throw unavailable("模型标签数量无效");
        }
        LinkedHashSet<String> tags = new LinkedHashSet<>();
        for (JsonNode tagNode : tagsNode) {
            if (!tagNode.isTextual()) throw unavailable("模型标签格式无效");
            String tag = tagNode.textValue().strip();
            int length = tag.codePointCount(0, tag.length());
            if (length < 1 || length > 20) throw unavailable("模型标签长度无效");
            if (!tags.add(tag)) throw unavailable("模型标签不能重复");
        }
        String summary = summaryNode.textValue().strip();
        int summaryLength = summary.codePointCount(0, summary.length());
        if (summaryLength < 1 || summaryLength > 120) throw unavailable("模型摘要长度无效");
        return new GeneratedContent(List.copyOf(tags), summary);
    }

    private static String normalizeInput(String text) {
        String input = text == null ? "" : text.strip();
        int length = input.codePointCount(0, input.length());
        if (length < 1 || length > 10000) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "正文长度须为 1–10000 字符");
        }
        return input;
    }

    private static ApiFailure unavailable(String message) {
        return new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "MODEL_UNAVAILABLE", message);
    }
}
