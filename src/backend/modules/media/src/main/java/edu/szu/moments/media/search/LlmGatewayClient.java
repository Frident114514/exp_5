package edu.szu.moments.media.search;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.szu.moments.media.search.SearchModels.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * 大模型检索网关：
 * 1. 仅从服务端环境变量（moments.search.llm-api-key）读取密钥，绝不写入日志或下发前端；
 * 2. 严格限制超时时间与每日全站/单用户调用额度；
 * 3. 模型不可用、超时、额度耗尽或输出异常时自动交由上层回退到普通规则检索，绝不允许模型生成或执行 SQL。
 */
@Component
public class LlmGatewayClient {
    private static final Logger LOG = LoggerFactory.getLogger(LlmGatewayClient.class);
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    private static final Pattern DATE_PATTERN = Pattern.compile("^[0-9]{4}-[0-9]{2}-[0-9]{2}$");

    private final SearchProperties properties;
    private final ObjectMapper json;
    private final Clock clock;
    private final HttpClient httpClient;
    private volatile LlmTransport transport;

    private final Object quotaLock = new Object();
    private volatile LocalDate quotaDate;
    private final AtomicInteger globalCallsToday = new AtomicInteger(0);
    private final Map<Long, AtomicInteger> userCallsToday = new ConcurrentHashMap<>();

    @Autowired
    public LlmGatewayClient(SearchProperties properties,
                            ObjectMapper json,
                            @Qualifier("mediaClock") Clock clock) {
        this.properties = properties;
        this.json = json;
        this.clock = clock;
        long timeoutMs = Math.max(500L, properties.getLlmTimeoutMs());
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(timeoutMs))
            .build();
        this.quotaDate = LocalDate.now(clock.withZone(BEIJING));
        this.transport = this::invokeOpenAiCompatibleHttp;
    }

    public LlmOutcome<ParsedSearchIntent> parseNaturalQuery(String rawQuery,
                                                            List<TargetType> requestedTargets,
                                                            ContentFilterType requestedContentType,
                                                            Long actorUserId) {
        QuotaDecision gate = checkAndConsumeQuota(actorUserId);
        if (!gate.allowed()) {
            return LlmOutcome.fallback(gate.reason());
        }

        LocalDate today = LocalDate.now(clock.withZone(BEIJING));
        String systemPrompt = """
            你是校园社区站内检索助手，只负责将用户自然语言转成受控 JSON 检索条件（严禁输出 SQL）。
            当前北京时间日期：%s。
            请严格返回一段 JSON 对象，包含字段：
            keyword(string|null, 检索核心词<=50字),
            tag(string|null, 标签名不含#<=20字),
            dateFrom(string|null, YYYY-MM-DD),
            dateTo(string|null, YYYY-MM-DD),
            contentType("ALL"|"TEXT"|"IMAGE"|"VIDEO"),
            targetTypes(数组, 可选值"POST","DISH","TEACHER"),
            hotTerm(string|null, 提炼后的2-20字短热搜词，不可直接返回冗长问句),
            intentSummary(string, 一句话概括检索意图)。
            """.formatted(today);

        try {
            String rawContent = transport.chatCompletion(
                systemPrompt,
                rawQuery,
                Duration.ofMillis(Math.max(300L, properties.getLlmTimeoutMs()))
            );
            ParsedSearchIntent parsed = parseIntentJson(rawContent, requestedTargets, requestedContentType);
            return LlmOutcome.success(parsed);
        } catch (Exception ex) {
            LOG.warn("LLM 查询理解调用失败，已回退普通检索: {}", ex.getClass().getSimpleName());
            if (isTimeoutException(ex)) {
                return LlmOutcome.timeoutFallback("智能搜索响应超时，已自动切换为普通关键词检索");
            }
            return LlmOutcome.fallback("智能搜索暂时不可用，已自动切换为普通关键词检索");
        }
    }

    public LlmOutcome<PostSuggestionPayload> suggestPostDraftAndTags(String text,
                                                                     List<String> existingTags,
                                                                     int maxTags,
                                                                     Long actorUserId,
                                                                     PostWritingStyle style) {
        QuotaDecision gate = checkAndConsumeQuota(actorUserId);
        if (!gate.allowed()) {
            return LlmOutcome.fallback(gate.reason());
        }
        String systemPrompt = """
            你是校园动态发布辅助助手。请根据用户已输入的初步想法，以“%s”风格提供1条发布文案建议（不超过150字，保持原意不编造事实）和最多 %d 个简洁校园标签（每个2-10字，不含#，不重复已有标签）。
            风格只影响表达，不能编造地点、人物、事件或经历。标签必须贴合实际内容，不为了凑数而生成。
            只允许返回 JSON：{"suggestedText":"...","suggestedTags":["..."],"reason":"建议理由"}
            """.formatted(style.label, maxTags);
        String userPrompt = "当前正文：" + text + "\n已有标签：" + (existingTags == null ? List.of() : existingTags);
        try {
            String rawContent = transport.chatCompletion(
                systemPrompt,
                userPrompt,
                Duration.ofMillis(Math.max(300L, properties.getLlmTimeoutMs()))
            );
            String jsonText = extractJsonObject(rawContent);
            JsonNode node = json.readTree(jsonText);
            String suggestedText = sanitizeText(node.path("suggestedText").asText(null), 180);
            List<String> tags = new ArrayList<>();
            for (JsonNode t : node.path("suggestedTags")) {
                String clean = sanitizeText(t.asText(""), 20);
                if (clean != null) {
                    if (clean.startsWith("#")) {
                        clean = clean.substring(1).trim();
                    }
                    if (!clean.isEmpty() && !tags.contains(clean)
                        && (existingTags == null || !existingTags.contains(clean)) && tags.size() < maxTags) {
                        tags.add(clean);
                    }
                }
            }
            String reason = sanitizeText(node.path("reason").asText(null), 120);
            if (reason == null) {
                reason = "根据当前正文提炼的表达与标签建议，请确认后再采用";
            }
            return LlmOutcome.success(new PostSuggestionPayload(suggestedText, List.copyOf(tags), reason));
        } catch (Exception ex) {
            LOG.warn("LLM 文案与标签建议调用失败，已回退规则建议: {}", ex.getClass().getSimpleName());
            if (isTimeoutException(ex)) {
                return LlmOutcome.timeoutFallback("智能建议响应超时，已切换为本地标签推荐");
            }
            return LlmOutcome.fallback("智能建议暂时不可用，已切换为本地标签推荐");
        }
    }

    public LlmOutcome<List<EntitySuggestionItem>> rankEntitySuggestions(String postText,
                                                                         List<CampusEntityItem> candidates,
                                                                         int maxSuggestions,
                                                                         Long actorUserId) {
        if (candidates == null || candidates.isEmpty()) {
            return LlmOutcome.success(List.of());
        }
        QuotaDecision gate = checkAndConsumeQuota(actorUserId);
        if (!gate.allowed()) {
            return LlmOutcome.fallback(gate.reason());
        }

        StringBuilder candidatePrompt = new StringBuilder();
        candidatePrompt.append("动态正文：").append(postText).append("\n候选实体（仅可从下列 ID 中选择，禁止编造）：\n");
        for (CampusEntityItem item : candidates) {
            candidatePrompt.append("- targetType=").append(item.targetType())
                .append(", id=").append(item.id())
                .append(", name=").append(item.name())
                .append(", subTitle=").append(item.subTitle() == null ? "" : item.subTitle())
                .append(", keywords=").append(item.keywords() == null ? List.of() : item.keywords())
                .append('\n');
        }
        String systemPrompt = """
            你是校园菜品与教师关联建议助手。请从给定候选中挑出最匹配的最多 %d 项，仅返回 JSON：
            {"suggestions":[{"targetType":"DISH|TEACHER","entityId":1,"reason":"匹配理由","confidence":0.9}]}
            禁止编造不在列表中的 ID，也不要执行或建议任何写库操作。
            """.formatted(maxSuggestions);

        try {
            String rawContent = transport.chatCompletion(
                systemPrompt,
                candidatePrompt.toString(),
                Duration.ofMillis(Math.max(300L, properties.getLlmTimeoutMs()))
            );
            List<EntitySuggestionItem> parsed = parseEntitySuggestionsJson(rawContent, candidates, maxSuggestions);
            return LlmOutcome.success(parsed);
        } catch (Exception ex) {
            LOG.warn("LLM 实体关联建议调用失败，已回退规则匹配: {}", ex.getClass().getSimpleName());
            return LlmOutcome.fallback("模型不可用或超时，已使用规则生成关联建议");
        }
    }

    public void setTransportForTest(LlmTransport transport) {
        this.transport = Objects.requireNonNull(transport);
    }

    public void resetTransportToDefault() {
        this.transport = this::invokeOpenAiCompatibleHttp;
    }

    public void resetQuotaCountersForTest() {
        synchronized (quotaLock) {
            this.quotaDate = LocalDate.now(clock.withZone(BEIJING));
            this.globalCallsToday.set(0);
            this.userCallsToday.clear();
        }
    }

    private QuotaDecision checkAndConsumeQuota(Long actorUserId) {
        if (!properties.isLlmEnabled()) {
            return new QuotaDecision(false, "模型理解已关闭，使用普通检索");
        }
        if (properties.getLlmApiKey() == null || properties.getLlmApiKey().isBlank()
                || properties.getLlmBaseUrl() == null || properties.getLlmBaseUrl().isBlank()) {
            return new QuotaDecision(false, "未配置模型服务地址或密钥，使用普通检索");
        }
        synchronized (quotaLock) {
            LocalDate today = LocalDate.now(clock.withZone(BEIJING));
            if (!today.equals(quotaDate)) {
                quotaDate = today;
                globalCallsToday.set(0);
                userCallsToday.clear();
            }
            if (properties.getLlmDailyGlobalQuota() <= 0
                    || globalCallsToday.get() >= properties.getLlmDailyGlobalQuota()) {
                return new QuotaDecision(false, "今日模型调用全局额度已用完，已回退普通检索");
            }
            if (actorUserId != null) {
                AtomicInteger userCounter = userCallsToday.computeIfAbsent(actorUserId, ignored -> new AtomicInteger(0));
                if (properties.getLlmDailyUserQuota() <= 0 || userCounter.get() >= properties.getLlmDailyUserQuota()) {
                    return new QuotaDecision(false, "今日个人模型调用额度已用完，已回退普通检索");
                }
                userCounter.incrementAndGet();
            }
            globalCallsToday.incrementAndGet();
            return new QuotaDecision(true, null);
        }
    }

    private String invokeOpenAiCompatibleHttp(String systemPrompt, String userPrompt, Duration timeout) throws Exception {
        String base = properties.getLlmBaseUrl().trim();
        String endpoint = base.endsWith("/") ? base + "chat/completions" : base + "/chat/completions";
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", properties.getLlmModel());
        payload.put("temperature", 0.1);
        payload.put("messages", List.of(
            Map.of("role", "system", "content", systemPrompt),
            Map.of("role", "user", "content", userPrompt)
        ));
        String requestBody = json.writeValueAsString(payload);

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(endpoint))
            .timeout(timeout)
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + properties.getLlmApiKey().trim())
            .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
            .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("LLM HTTP " + response.statusCode());
        }
        JsonNode root = json.readTree(response.body());
        JsonNode contentNode = root.path("choices").path(0).path("message").path("content");
        if (contentNode.isMissingNode() || contentNode.asText().isBlank()) {
            throw new IllegalStateException("LLM empty content");
        }
        return contentNode.asText();
    }

    private ParsedSearchIntent parseIntentJson(String rawContent,
                                               List<TargetType> requestedTargets,
                                               ContentFilterType requestedContentType) throws Exception {
        String jsonText = extractJsonObject(rawContent);
        JsonNode node = json.readTree(jsonText);
        if (!node.isObject()) {
            throw new IllegalArgumentException("Expected JSON object from LLM");
        }
        String keyword = sanitizeText(node.path("keyword").isNull() ? null : node.path("keyword").asText(null), 100);
        String tag = sanitizeText(node.path("tag").isNull() ? null : node.path("tag").asText(null), 20);
        if (tag != null && tag.startsWith("#")) {
            tag = sanitizeText(tag.substring(1), 20);
        }
        String dateFrom = sanitizeDate(node.path("dateFrom").isNull() ? null : node.path("dateFrom").asText(null));
        String dateTo = sanitizeDate(node.path("dateTo").isNull() ? null : node.path("dateTo").asText(null));
        if (dateFrom != null && dateTo != null && dateFrom.compareTo(dateTo) > 0) {
            dateTo = dateFrom;
        }
        ContentFilterType contentType = requestedContentType != null && requestedContentType != ContentFilterType.ALL
            ? requestedContentType
            : parseContentType(node.path("contentType").asText("ALL"));
        List<TargetType> targetTypes = parseTargetTypes(node.path("targetTypes"), requestedTargets);
        String hotTerm = sanitizeText(node.path("hotTerm").isNull() ? null : node.path("hotTerm").asText(null), 20);
        if (hotTerm == null) {
            hotTerm = sanitizeText(keyword != null ? keyword : tag, 20);
        }
        String summary = sanitizeText(node.path("intentSummary").asText(null), 80);
        if (summary == null) {
            summary = "为你整理的公开内容";
        }
        return new ParsedSearchIntent(keyword, tag, dateFrom, dateTo, contentType, targetTypes, hotTerm, summary);
    }

    private List<EntitySuggestionItem> parseEntitySuggestionsJson(String rawContent,
                                                                  List<CampusEntityItem> candidates,
                                                                  int maxSuggestions) throws Exception {
        String jsonText = extractJsonObject(rawContent);
        JsonNode root = json.readTree(jsonText);
        JsonNode arr = root.path("suggestions");
        if (!arr.isArray()) {
            throw new IllegalArgumentException("Missing suggestions array");
        }
        Map<String, CampusEntityItem> byKey = new HashMap<>();
        for (CampusEntityItem c : candidates) {
            byKey.put(c.targetType().name() + ":" + c.id(), c);
        }
        List<EntitySuggestionItem> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode item : arr) {
            if (out.size() >= maxSuggestions) {
                break;
            }
            TargetType type;
            try {
                type = TargetType.valueOf(item.path("targetType").asText("").trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                continue;
            }
            long id = item.path("entityId").asLong(-1);
            String key = type.name() + ":" + id;
            CampusEntityItem entity = byKey.get(key);
            if (entity == null || !seen.add(key)) {
                continue;
            }
            String reason = sanitizeText(item.path("reason").asText(null), 120);
            if (reason == null) {
                reason = "模型语义关联匹配";
            }
            double confidence = Math.max(0.1, Math.min(1.0, item.path("confidence").asDouble(0.85)));
            out.add(new EntitySuggestionItem(type, entity.id(), entity.name(), entity.subTitle(), reason, confidence));
        }
        return out;
    }

    private static String extractJsonObject(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("Null LLM content");
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("No JSON object in LLM response");
        }
        return raw.substring(start, end + 1);
    }

    private static String sanitizeText(String raw, int maxCodePoints) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.replaceAll("\\s+", " ").trim();
        if (trimmed.codePointCount(0, trimmed.length()) > maxCodePoints) {
            int end = trimmed.offsetByCodePoints(0, maxCodePoints);
            trimmed = trimmed.substring(0, end).trim();
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String sanitizeDate(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return DATE_PATTERN.matcher(trimmed).matches() ? trimmed : null;
    }

    private static ContentFilterType parseContentType(String raw) {
        if (raw == null) {
            return ContentFilterType.ALL;
        }
        try {
            return ContentFilterType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return ContentFilterType.ALL;
        }
    }

    private static List<TargetType> parseTargetTypes(JsonNode node, List<TargetType> requested) {
        if (requested != null && !requested.isEmpty()) {
            return List.copyOf(new LinkedHashSet<>(requested));
        }
        if (node == null || !node.isArray() || node.isEmpty()) {
            return List.of(TargetType.POST);
        }
        Set<TargetType> set = new LinkedHashSet<>();
        for (JsonNode entry : node) {
            try {
                set.add(TargetType.valueOf(entry.asText("").trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return set.isEmpty() ? List.of(TargetType.POST) : List.copyOf(set);
    }

    private static boolean isTimeoutException(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof TimeoutException || cur instanceof HttpTimeoutException) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    @FunctionalInterface
    public interface LlmTransport {
        String chatCompletion(String systemPrompt, String userPrompt, Duration timeout) throws Exception;
    }

    private record QuotaDecision(boolean allowed, String reason) {}

    public record PostSuggestionPayload(String suggestedText, List<String> suggestedTags, String reason) {}

    public record LlmOutcome<T>(boolean succeeded, T value, String fallbackReason, boolean timedOut) {
        public static <T> LlmOutcome<T> success(T value) {
            return new LlmOutcome<>(true, value, null, false);
        }

        public static <T> LlmOutcome<T> fallback(String reason) {
            return new LlmOutcome<>(false, null, reason, false);
        }

        public static <T> LlmOutcome<T> timeoutFallback(String reason) {
            return new LlmOutcome<>(false, null, reason, true);
        }
    }
}
