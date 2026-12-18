package edu.szu.moments.media.search;

import java.time.Instant;
import java.util.List;

import edu.szu.moments.posts.PostModels.Author;

public final class SearchModels {
    private SearchModels() {}

    public enum TargetType {
        POST, DISH, TEACHER
    }

    public enum ContentFilterType {
        ALL, TEXT, IMAGE, VIDEO
    }

    /** AUTO 走既有模型理解+有界回退；KEYWORD 保证零模型调用，只做真实关键词检索。 */
    public enum SearchMode {
        AUTO, KEYWORD
    }

    public record NaturalSearchRequest(
        String query,
        List<TargetType> targetTypes,
        ContentFilterType contentType,
        Integer page,
        Integer pageSize,
        SearchMode mode
    ) {
        public NaturalSearchRequest(String query,
                                    List<TargetType> targetTypes,
                                    ContentFilterType contentType,
                                    Integer page,
                                    Integer pageSize) {
            this(query, targetTypes, contentType, page, pageSize, SearchMode.AUTO);
        }
    }

    public record ParsedSearchIntent(
        String keyword,
        String tag,
        String dateFrom,
        String dateTo,
        ContentFilterType contentType,
        List<TargetType> targetTypes,
        String hotTerm,
        String intentSummary
    ) {}

    public record SearchResultItem(
        TargetType targetType,
        long targetId,
        String title,
        String excerpt,
        String coverUrl,
        Double durationSeconds,
        List<String> tags,
        String matchReason,
        String openPath,
        Author author,
        Instant createdAt
    ) {}

    public record NaturalSearchResponse(
        String query,
        String status,
        String engineMode,
        String fallbackReason,
        /** 面向用户的结果性短介绍，最多 40 字符；不含提示词/分析/引擎/降级等过程信息。 */
        String displayText,
        ParsedSearchIntent parsedIntent,
        List<SearchResultItem> items,
        int page,
        int pageSize,
        long total,
        boolean empty,
        String emptyMessage
    ) {}

    public record HotSearchItem(
        int rank,
        String term,
        long heatCount,
        Instant lastSearchedAt
    ) {}

    public record HotSearchResponse(
        int windowDays,
        String windowStartDate,
        String windowEndDate,
        Instant generatedAt,
        List<HotSearchItem> items
    ) {}

    public record CampusEntityItem(
        TargetType targetType,
        long id,
        String name,
        String subTitle,
        List<String> keywords,
        String coverUrl
    ) {}

    public record EntitySuggestionRequest(
        String text,
        List<TargetType> targetTypes,
        Integer maxSuggestions
    ) {}

    public record EntitySuggestionItem(
        TargetType targetType,
        long entityId,
        String name,
        String subTitle,
        String reason,
        double confidence
    ) {}

    public record EntitySuggestionResponse(
        String engineMode,
        String fallbackReason,
        boolean autoSaved,
        List<EntitySuggestionItem> suggestions
    ) {}

    public record BlockHotTermRequest(
        String term,
        boolean blocked,
        String reason
    ) {}

    public record BlockHotTermResponse(
        String normalizedTerm,
        boolean blocked,
        String reason
    ) {}

    public record BlockedHotTermItem(
        String term,
        String normalizedTerm,
        String reason,
        long blockedBy,
        Instant createdAt
    ) {}

    public record BlockedHotTermsResponse(
        List<BlockedHotTermItem> items
    ) {}

    public record PostSuggestionRequest(
        String text,
        List<String> existingTags,
        Integer maxTags,
        String style,
        /** 已上传成功的素材 ID（本人所有）；可与 text 共同生成建议，二者皆空才拒绝。 */
        List<Long> mediaIds
    ) {
        /** 兼容纯文字调用（旧前端只传 text/existingTags/maxTags/style）。 */
        public PostSuggestionRequest(String text, List<String> existingTags, Integer maxTags, String style) {
            this(text, existingTags, maxTags, style, List.of());
        }
    }

    public enum PostWritingStyle {
        NATURAL("自然日常"), LITERARY("清新文艺"), MELANCHOLY("含蓄伤感"),
        SUNNY("阳光积极"), CHUNIBYO("中二热血");

        public final String label;
        PostWritingStyle(String label) { this.label = label; }
    }

    public record PostSuggestionResponse(
        String engineMode,
        String fallbackReason,
        boolean autoApplied,
        String suggestedText,
        List<String> suggestedTags,
        String reason
    ) {}
}
