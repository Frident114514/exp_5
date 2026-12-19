package edu.szu.moments.media.search;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

import edu.szu.moments.media.MediaFailure;
import edu.szu.moments.media.MediaModels.MediaSummaryView;
import edu.szu.moments.media.MediaService;
import edu.szu.moments.media.search.LlmGatewayClient.LlmOutcome;
import edu.szu.moments.media.search.LlmGatewayClient.PostSuggestionPayload;
import edu.szu.moments.media.search.SearchModels.*;
import edu.szu.moments.posts.IdentityPort;
import edu.szu.moments.posts.PostFailure;
import edu.szu.moments.posts.PostFilter;
import edu.szu.moments.posts.PostModels.*;
import edu.szu.moments.posts.PostService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * M03 站内自然语言搜索、实体关联建议与十大热搜服务：
 * - POST 检索严格委托给 M02 PostService.publicList(PostFilter)，绝不另写 SQL 或绕过权限/可见性；
 * - 列表媒体封面与时长通过 MediaService.getPublishedSummaries 从缓存读取，不下载完整视频；
 * - 模型超时/失败/额度耗尽时自动回退至 RuleBasedQueryParser 普通检索；
 * - 菜品/老师关联建议仅返回候选与理由，绝不自动写库。
 */
@Service
public class SiteSearchService {
    private static final Logger LOG = LoggerFactory.getLogger(SiteSearchService.class);
    private static final String MODE_LLM = "LLM";
    private static final String MODE_FALLBACK = "FALLBACK_KEYWORD";
    private static final String MODE_KEYWORD = "KEYWORD";

    /** 面向用户的固定文案（第5周契约）：有结果 / 无结果 / 失败，均由服务端校验，不依赖模型。 */
    static final String DISPLAY_RESULT = "为你找到相关的校园动态。";
    static final String DISPLAY_EMPTY = "暂时没找到相关内容，换个关键词试试。";
    static final String DISPLAY_FAILURE = "暂时无法搜索，请稍后再试。";
    private static final int DISPLAY_MAX_CHARS = 40;
    /** 一次发布联合建议最多 2 次模型调用：多模态 1 次 + 不支持图像时纯文字 1 次。 */
    public static final int MAX_SUGGESTION_LLM_CALLS = 2;
    /** 剩余预算低于该值就不再发起纯文字回退，避免多一次几乎必然超时的调用。 */
    private static final long MIN_FALLBACK_TIMEOUT_MS = 300L;

    private final PostService postService;
    private final MediaService mediaService;
    private final IdentityPort identity;
    private final CampusEntityCatalogPort entityCatalog;
    private final LlmGatewayClient llmClient;
    private final RuleBasedQueryParser ruleParser;
    private final HotSearchStore hotSearchStore;
    private final SearchProperties properties;
    private final SuggestionMediaResolver suggestionMediaResolver;
    private final SuggestionMediaProperties suggestionMediaProperties;

    public SiteSearchService(PostService postService,
                             MediaService mediaService,
                             IdentityPort identity,
                             CampusEntityCatalogPort entityCatalog,
                             LlmGatewayClient llmClient,
                             RuleBasedQueryParser ruleParser,
                             HotSearchStore hotSearchStore,
                             SearchProperties properties,
                             SuggestionMediaResolver suggestionMediaResolver,
                             SuggestionMediaProperties suggestionMediaProperties) {
        this.postService = postService;
        this.mediaService = mediaService;
        this.identity = identity;
        this.entityCatalog = entityCatalog;
        this.llmClient = llmClient;
        this.ruleParser = ruleParser;
        this.hotSearchStore = hotSearchStore;
        this.properties = properties;
        this.suggestionMediaResolver = suggestionMediaResolver;
        this.suggestionMediaProperties = suggestionMediaProperties;
    }

    public NaturalSearchResponse naturalSearch(NaturalSearchRequest request) {
        if (request == null || request.query() == null || request.query().isBlank()) {
            throw MediaFailure.invalidFile("搜索内容不能为空");
        }
        String rawQuery = request.query().trim();
        if (rawQuery.codePointCount(0, rawQuery.length()) > 200) {
            throw MediaFailure.invalidFile("搜索内容过长（最多 200 字）");
        }

        int page = request.page() == null ? 1 : request.page();
        int pageSize = request.pageSize() == null ? 10 : request.pageSize();
        if (page < 1 || pageSize < 1 || pageSize > 50) {
            throw MediaFailure.invalidFile("分页参数超出范围");
        }

        long startNanos = System.nanoTime();
        Long activeUserId = tryResolveActiveUserId();
        SearchMode mode = request.mode() == null ? SearchMode.AUTO : request.mode();
        LlmOutcome<ParsedSearchIntent> llmOutcome = mode == SearchMode.KEYWORD
            ? LlmOutcome.fallback(null)
            : llmClient.parseNaturalQuery(
                rawQuery,
                request.targetTypes(),
                request.contentType(),
                activeUserId
            );
        long llmElapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;

        String engineMode;
        String fallbackReason;
        ParsedSearchIntent intent;
        if (mode == SearchMode.KEYWORD) {
            engineMode = MODE_KEYWORD;
            fallbackReason = null;
            intent = ruleParser.parse(rawQuery, request.targetTypes(), request.contentType());
        } else if (llmOutcome.succeeded() && llmOutcome.value() != null) {
            engineMode = MODE_LLM;
            fallbackReason = null;
            intent = llmOutcome.value();
        } else {
            engineMode = MODE_FALLBACK;
            fallbackReason = llmOutcome.fallbackReason();
            intent = ruleParser.parse(rawQuery, request.targetTypes(), request.contentType());
        }
        // 用户可见介绍最多 80 字，且只保留结果性描述，不展示检索步骤或模型过程。
        intent = userFacingIntent(intent);

        List<ScoredResult> postResults = List.of();
        long postTotal = 0L;
        String effectiveKeyword = intent.keyword();
        if (intent.targetTypes().contains(TargetType.POST)) {
            PostSearchBundle bundle = searchPostsViaM02(intent);
            postResults = bundle.items();
            postTotal = bundle.total();
            effectiveKeyword = bundle.effectiveKeyword();
        }

        List<ScoredResult> entityResults = searchCampusEntities(intent, rawQuery);
        List<ScoredResult> allScored = new ArrayList<>(postResults.size() + entityResults.size());
        allScored.addAll(entityResults);
        allScored.addAll(postResults);

        // 统一按相关度降序 -> 发布时间倒序 -> 稳定 ID 倒序排序
        List<SearchResultItem> sorted = allScored.stream()
            .sorted(Comparator
                .comparingInt(ScoredResult::score).reversed()
                .thenComparing(r -> r.item().createdAt(), Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(r -> r.item().targetId(), Comparator.reverseOrder()))
            .map(ScoredResult::item)
            .toList();

        int fromIdx = (page - 1) * pageSize;
        List<SearchResultItem> paged = fromIdx >= sorted.size()
            ? List.of()
            : sorted.subList(fromIdx, Math.min(sorted.size(), fromIdx + pageSize));
        long total = Math.max(sorted.size(), postTotal + entityResults.size());

        boolean empty = paged.isEmpty();
        String status;
        if (empty) {
            status = "EMPTY";
        } else if (MODE_LLM.equals(engineMode) || MODE_KEYWORD.equals(engineMode)) {
            status = "OK";
        } else if (llmOutcome.timedOut()) {
            status = "TIMEOUT_FALLBACK";
        } else {
            status = "DEGRADED_FALLBACK";
        }
        // 面向用户的介绍统一为 displayText（三类固定文案，服务端校验 ≤40 字符）。
        // 介绍生成失败（含模型超时/输出不合格）只影响展示文案，真实检索结果照常返回。
        String displayText = buildDisplayText(empty, intent, engineMode);
        String emptyMessage = empty ? DISPLAY_EMPTY : null;
        // 兼容旧前端：intentSummary 同步为同一条 40 字短句，避免展示 80 字旧介绍或过程信息。
        intent = new ParsedSearchIntent(
            intent.keyword(), intent.tag(), intent.dateFrom(), intent.dateTo(),
            intent.contentType(), intent.targetTypes(), intent.hotTerm(), displayText
        );

        // 只有真实命中公开结果、原始查询不含隐私信息且为已登录普通用户时才记录核心短关键词至热搜，防止零命中刷词、隐私上榜或泄露长句
        if (!empty && activeUserId != null && intent.hotTerm() != null && !hotSearchStore.containsPrivacyInfo(rawQuery)) {
            hotSearchStore.recordSearch(activeUserId, intent.hotTerm());
        }

        long totalMs = (System.nanoTime() - startNanos) / 1_000_000L;
        LOG.info("search completed mode={} llmMs={} totalMs={} status={} hits={}",
            engineMode, llmElapsedMs, totalMs, status, paged.size());

        return new NaturalSearchResponse(
            rawQuery,
            status,
            engineMode,
            fallbackReason,
            displayText,
            intent,
            paged,
            page,
            pageSize,
            total,
            empty,
            emptyMessage
        );
    }

    /**
     * 生成面向用户的固定介绍文案：有结果 / 无结果 / 介绍生成失败三类。
     * 仅用经过清洗的关键词拼接，绝不输出模型原文、引擎模式、降级原因或内部相关度。
     * 结果性文案最多 DISPLAY_MAX_CHARS 个字符，超长则退回无关键词的固定短句。
     */
    private static String buildDisplayText(boolean empty, ParsedSearchIntent intent, String engineMode) {
        if (empty) {
            return DISPLAY_EMPTY;
        }
        // 模型超时/降级不影响真实结果：介绍按“有结果”固定文案给出，不暴露失败细节。
        if (intent == null || intent.keyword() == null || intent.keyword().isBlank()) {
            return DISPLAY_RESULT;
        }
        String kw = intent.keyword().replaceAll("\\s+", " ").trim();
        String candidate = "为你找到与" + kw + "相关的动态。";
        if (candidate.codePointCount(0, candidate.length()) > DISPLAY_MAX_CHARS) {
            // 关键词过长时去掉关键词，保证服务端长度校验通过。
            return DISPLAY_RESULT;
        }
        return candidate;
    }

    public HotSearchResponse hotSearches() {
        return hotSearchStore.topHotSearches();
    }

    @Transactional
    public EntitySuggestionResponse suggestEntities(EntitySuggestionRequest request) {
        Actor actor = requireRole(Role.USER);
        identity.lockActiveActor(actor);
        if (request == null || request.text() == null || request.text().isBlank()) {
            throw MediaFailure.invalidFile("动态内容不能为空");
        }
        String text = request.text().trim();
        int max = request.maxSuggestions() == null ? 5 : Math.max(1, Math.min(10, request.maxSuggestions()));
        Set<TargetType> allowed = (request.targetTypes() == null || request.targetTypes().isEmpty())
            ? Set.of(TargetType.DISH, TargetType.TEACHER)
            : new HashSet<>(request.targetTypes());

        List<CampusEntityItem> catalog = entityCatalog.listActiveEntities().stream()
            .filter(e -> allowed.contains(e.targetType()))
            .toList();
        if (catalog.isEmpty()) {
            return new EntitySuggestionResponse(MODE_FALLBACK, "当前暂无可用菜品/教师目录，返回空建议", false, List.of());
        }

        LlmOutcome<List<EntitySuggestionItem>> llmOutcome = llmClient.rankEntitySuggestions(
            text, catalog, max, actor.id()
        );
        if (llmOutcome.succeeded() && llmOutcome.value() != null && !llmOutcome.value().isEmpty()) {
            return new EntitySuggestionResponse(MODE_LLM, null, false, llmOutcome.value());
        }

        List<EntitySuggestionItem> ruleMatches = matchEntitiesByRules(text, catalog, max);
        return new EntitySuggestionResponse(MODE_FALLBACK, llmOutcome.fallbackReason(), false, ruleMatches);
    }

    @Transactional
    public BlockHotTermResponse setHotTermBlocked(BlockHotTermRequest request) {
        Actor actor = requireRole(Role.ADMIN);
        identity.lockActiveActor(actor);
        if (request == null || request.term() == null || request.term().isBlank()) {
            throw MediaFailure.invalidFile("热搜词不能为空");
        }
        String cleanReason = request.reason() == null ? "" : request.reason().trim();
        try {
            String normalized = hotSearchStore.setBlocked(request.term(), request.blocked(), actor.id(), cleanReason);
            return new BlockHotTermResponse(normalized, request.blocked(), cleanReason);
        } catch (IllegalArgumentException ex) {
            throw MediaFailure.invalidFile(ex.getMessage());
        }
    }

    @Transactional
    public BlockedHotTermsResponse listBlockedHotTerms() {
        Actor actor = requireRole(Role.ADMIN);
        identity.lockActiveActor(actor);
        return new BlockedHotTermsResponse(hotSearchStore.listBlockedTerms());
    }

    /**
     * 动态文案润色与标签建议（只读不自动写库，由前端用户确认后主动采用）。
     * text 与 mediaIds 可同时存在、也可只有其一；二者都空才拒绝。
     * 只在开头做短身份校验，不在等待模型期间持有用户行锁或数据库连接。
     */
    public PostSuggestionResponse suggestPostDraft(PostSuggestionRequest request) {
        // 请求级总预算从入口起算：素材读图/抽帧、模型调用、纯文字回退共用同一个 deadline，
        // 避免素材处理阶段不计入预算而在前端 25 秒限制之外继续叠加。
        long totalBudgetMs = Math.max(MIN_FALLBACK_TIMEOUT_MS + 1,
            suggestionMediaProperties.getTotalTimeoutMs());
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(totalBudgetMs);
        Actor actor = requireRole(Role.USER);
        String rawText = request == null || request.text() == null ? "" : request.text().trim();
        List<Long> mediaIds = request == null || request.mediaIds() == null ? List.of() : request.mediaIds();
        if (rawText.isEmpty() && mediaIds.isEmpty()) {
            throw MediaFailure.invalidFile("请先填写想法或选择素材");
        }
        int maxTags = request.maxTags() == null ? 5 : Math.max(1, Math.min(8, request.maxTags()));
        List<String> existing = request.existingTags() == null ? List.of() : request.existingTags();
        PostWritingStyle style;
        try {
            style = request.style() == null || request.style().isBlank()
                ? PostWritingStyle.NATURAL : PostWritingStyle.valueOf(request.style());
        } catch (IllegalArgumentException ex) {
            throw MediaFailure.invalidFile("请选择支持的文案风格");
        }

        // 读取并校验本人素材（归属/状态/过期/数量），图片缩放、视频抽帧，全部为只读外部调用。
        SuggestionMediaResolver.ResolvedMedia resolved;
        try {
            resolved = suggestionMediaResolver.resolve(actor.id(), mediaIds, deadline);
        } catch (IllegalArgumentException ex) {
            throw MediaFailure.invalidFile(ex.getMessage());
        }
        boolean requestedMedia = !mediaIds.isEmpty();
        if (requestedMedia && resolved.dataUrls().isEmpty() && rawText.isEmpty()) {
            // 只有素材、且全部解析失败：绝不能以通用文案请求冒充“素材分析成功”。
            throw MediaFailure.invalidFile("所选素材无法分析，请重新选择素材或填写想法");
        }
        String textForRule = rawText;

        // 素材处理已消耗的部分同样从总预算扣除；剩余不足一次有效调用时直接规则兜底。
        int llmCalls = 0;
        LlmOutcome<PostSuggestionPayload> llmOutcome;
        // 发布建议使用独立总预算，不受搜索的 15 秒单次预算截断。
        Duration modelBudget = remainingTimeout(deadline, totalBudgetMs);
        if (modelBudget.toMillis() < MIN_FALLBACK_TIMEOUT_MS) {
            llmOutcome = LlmOutcome.fallback("素材处理耗时过长，已切换为本地标签推荐");
        } else if (!resolved.dataUrls().isEmpty()) {
            llmCalls++;
            llmOutcome = llmClient.suggestPostDraftWithMedia(rawText, existing, maxTags, actor.id(), style,
                resolved.dataUrls(), modelBudget);
        } else {
            llmCalls++;
            llmOutcome = llmClient.suggestPostDraftAndTags(rawText, existing, maxTags, actor.id(), style,
                modelBudget);
        }
        // 网关不支持图像消息（含真实 HTTP 4xx）：用同一模型按纯文字再请求一次，不换模型、不假装看图。
        boolean imageUnsupported = !llmOutcome.succeeded()
            && LlmGatewayClient.IMAGE_UNSUPPORTED_REASON.equals(llmOutcome.fallbackReason());
        if (imageUnsupported && !rawText.isEmpty() && llmCalls < MAX_SUGGESTION_LLM_CALLS) {
            Duration remaining = remainingTimeout(deadline, Long.MAX_VALUE);
            if (remaining.toMillis() >= MIN_FALLBACK_TIMEOUT_MS) {
                llmCalls++;
                // 复用首次调用已消耗的额度，不重复扣费；超时只使用剩余预算。
                llmOutcome = llmClient.suggestPostDraftAsTextAfterImageFallback(
                    rawText, existing, maxTags, style, remaining);
            }
        }

        if (llmOutcome.succeeded() && llmOutcome.value() != null) {
            PostSuggestionPayload payload = llmOutcome.value();
            if (hasUsableSuggestion(payload)) {
                String suggested = payload.suggestedText() != null ? payload.suggestedText() : rawText;
                return new PostSuggestionResponse(
                    MODE_LLM, null, false, suggested, payload.suggestedTags(),
                    buildSuggestionReason(payload.reason(), resolved)
                );
            }
            // 模型“成功”却既无文案也无合规标签：同样不能让前端误判为已生成建议。
            llmOutcome = LlmOutcome.fallback("模型未产出可用建议");
        }

        if (rawText.isEmpty()) {
            // 只有素材（含视频关键帧）、没有文字想法，且模型超时/失败/空结果时：
            // 返回明确失败状态与可操作提示，不回传空文案 + 凭空规则标签，也不把未经看图的通用文案包装成看图成果。
            throw MediaFailure.invalidFile("暂时无法根据素材生成建议，请补充文字想法或稍后重试");
        }

        List<String> fallbackTags = suggestTagsByRule(textForRule, existing, maxTags);
        return new PostSuggestionResponse(
            MODE_FALLBACK,
            llmOutcome.fallbackReason(),
            false,
            rawText,
            fallbackTags,
            buildSuggestionReason("先按文字内容匹配了校园标签，可继续手动编辑或稍后重试", resolved)
        );
    }

    /** 只有非空文案或非空合规标签才算一条可展示的建议，避免 200 空结果被当成建议成功。 */
    private static boolean hasUsableSuggestion(PostSuggestionPayload payload) {
        if (payload == null) {
            return false;
        }
        String text = payload.suggestedText();
        return (text != null && !text.isBlank())
            || (payload.suggestedTags() != null && !payload.suggestedTags().isEmpty());
    }

    /** 计算总预算内的剩余超时，并受单次调用上限约束。 */
    private static Duration remainingTimeout(long deadlineNanos, long capMs) {
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0) {
            return Duration.ZERO;
        }
        long millis = Math.min(capMs, remainingNanos / 1_000_000L);
        return Duration.ofMillis(Math.max(1L, millis));
    }

    /** 明确区分“素材解析失败”与“超预算跳过”，避免把纯文字建议说成已分析画面。 */
    private static String buildSuggestionReason(String base, SuggestionMediaResolver.ResolvedMedia resolved) {
        StringBuilder sb = new StringBuilder(base == null ? "" : base);
        if (resolved.failed() > 0) {
            sb.append("（有 ").append(resolved.failed())
                .append(" 个素材无法解析，未据此生成画面描述，请重新选择素材或仅依据文字）");
        }
        if (resolved.skipped() > 0) {
            sb.append("（有 ").append(resolved.skipped()).append(" 个素材超出分析预算被跳过，可分批选择）");
        }
        return sb.toString();
    }

    private List<String> suggestTagsByRule(String text, List<String> existing, int maxTags) {
        Map<String, String> keywordToTag = new LinkedHashMap<>();
        keywordToTag.put("晚霞", "校园晚霞");
        keywordToTag.put("操场", "操场");
        keywordToTag.put("图书馆", "图书馆");
        keywordToTag.put("食堂", "校园美食");
        keywordToTag.put("饭", "校园美食");
        keywordToTag.put("求助", "校园求助");
        keywordToTag.put("失物", "失物招领");
        keywordToTag.put("招领", "失物招领");
        keywordToTag.put("招募", "搭子招募");
        keywordToTag.put("志愿", "志愿活动");
        keywordToTag.put("摄影", "校园摄影");
        keywordToTag.put("夜跑", "运动打卡");
        keywordToTag.put("课程", "学习交流");
        keywordToTag.put("老师", "课程老师");

        Set<String> existingSet = new HashSet<>(existing);
        List<String> out = new ArrayList<>();
        for (var entry : keywordToTag.entrySet()) {
            if (text.contains(entry.getKey())
                    && !existingSet.contains(entry.getValue())
                    && !out.contains(entry.getValue())) {
                out.add(entry.getValue());
                if (out.size() >= maxTags) {
                    break;
                }
            }
        }
        if (out.isEmpty() && !existingSet.contains("校园日常")) {
            out.add("校园日常");
        }
        return List.copyOf(out);
    }

    private PostSearchBundle searchPostsViaM02(ParsedSearchIntent intent) {
        boolean needContentTypeFilter = intent.contentType() != null && intent.contentType() != ContentFilterType.ALL;
        PostPageAndReason queried = executeM02Query(intent, 1, 50);
        List<PostView> candidates = queried.pageView().items();
        long rawTotal = queried.pageView().total();

        List<PostView> filtered = needContentTypeFilter
            ? candidates.stream().filter(p -> matchesContentType(p, intent.contentType())).toList()
            : candidates;

        long total = needContentTypeFilter ? filtered.size() : rawTotal;
        if (filtered.isEmpty()) {
            return new PostSearchBundle(List.of(), total, queried.effectiveKeyword());
        }

        // 批量读取封面与缓存视频时长（绝不下载完整视频）
        List<Long> mediaIds = filtered.stream()
            .flatMap(p -> p.media().stream())
            .map(MediaView::id)
            .distinct()
            .toList();
        Map<Long, MediaSummaryView> summaryById = new HashMap<>();
        for (MediaSummaryView s : mediaService.getPublishedSummaries(mediaIds)) {
            summaryById.put(s.id(), s);
        }

        List<ScoredResult> items = new ArrayList<>(filtered.size());
        for (PostView post : filtered) {
            String coverUrl = null;
            Double durationSeconds = null;
            if (!post.media().isEmpty()) {
                MediaView primary = post.media().getFirst();
                MediaSummaryView summary = summaryById.get(primary.id());
                coverUrl = summary != null ? summary.coverUrl() : "/api/v1/media/" + primary.id() + "/cover";
                if (summary != null) {
                    durationSeconds = summary.durationSeconds();
                }
            }
            int score = scorePostRelevance(post, intent, queried.effectiveKeyword());
            String reason = buildPostMatchReason(post, intent, queried.effectiveKeyword(), durationSeconds);
            SearchResultItem item = new SearchResultItem(
                TargetType.POST,
                post.id(),
                excerpt(post.text(), 28),
                excerpt(post.text(), 90),
                coverUrl,
                durationSeconds,
                post.tags(),
                reason,
                "/pages/post/detail?id=" + post.id(),
                post.author(),
                post.createdAt()
            );
            items.add(new ScoredResult(item, score));
        }
        return new PostSearchBundle(items, total, queried.effectiveKeyword());
    }

    private int scorePostRelevance(PostView post, ParsedSearchIntent intent, String effectiveKeyword) {
        int score = 0;
        String text = post.text() == null ? "" : post.text().toLowerCase(Locale.ROOT);
        if (effectiveKeyword != null && !effectiveKeyword.isBlank()) {
            String kw = effectiveKeyword.toLowerCase(Locale.ROOT);
            if (text.contains(kw)) {
                score += 100;
                if (text.startsWith(kw)) {
                    score += 20;
                }
            } else {
                for (String token : kw.split("\\s+")) {
                    if (!token.isBlank() && text.contains(token)) {
                        score += 35;
                    }
                }
            }
        }
        if (intent.tag() != null && post.tags().contains(intent.tag())) {
            score += 40;
        }
        if (intent.contentType() != null && intent.contentType() != ContentFilterType.ALL
                && matchesContentType(post, intent.contentType())) {
            score += 15;
        }
        return score;
    }

    /**
     * 整句无命中时，只允许用原查询中的最长词重试一次；日期/标签等硬条件保持不变。
     * 对外仍展示原关键词，扩展词只用于召回，不能覆盖用户原词。
     */
    private PostPageAndReason executeM02Query(ParsedSearchIntent intent, int page, int pageSize) {
        String kw = intent.keyword();
        PostFilter primary = safeParseFilter(intent.dateFrom(), intent.dateTo(), intent.tag(), kw, page, pageSize);
        PageView<PostView> result = postService.publicList(primary);
        if (!result.items().isEmpty() || kw == null || !kw.contains(" ")) {
            return new PostPageAndReason(result, kw);
        }
        String longestToken = Arrays.stream(kw.split("\\s+"))
            .filter(t -> !t.isBlank())
            .max(Comparator.comparingInt(String::length))
            .orElse(null);
        if (longestToken != null && !longestToken.equals(kw)) {
            PostFilter retry = safeParseFilter(
                intent.dateFrom(), intent.dateTo(), intent.tag(), longestToken, page, pageSize);
            PageView<PostView> retried = postService.publicList(retry);
            if (!retried.items().isEmpty()) {
                return new PostPageAndReason(retried, kw);
            }
        }
        return new PostPageAndReason(result, kw);
    }

    private static PostFilter safeParseFilter(String dateFrom, String dateTo, String tag, String keyword, int page, int pageSize) {
        try {
            return PostFilter.parse(dateFrom, dateTo, tag, keyword, null, page, pageSize);
        } catch (PostFailure invalidDateOrParam) {
            return PostFilter.parse(null, null, tag, keyword, null, page, pageSize);
        }
    }

    private List<ScoredResult> searchCampusEntities(ParsedSearchIntent intent, String rawQuery) {
        boolean wantDish = intent.targetTypes().contains(TargetType.DISH);
        boolean wantTeacher = intent.targetTypes().contains(TargetType.TEACHER);
        if (!wantDish && !wantTeacher) {
            return List.of();
        }
        String probeText = ((intent.keyword() != null ? intent.keyword() + " " : "") + rawQuery).toLowerCase(Locale.ROOT);
        List<ScoredResult> results = new ArrayList<>();
        for (CampusEntityItem item : entityCatalog.listActiveEntities()) {
            if (item.targetType() == TargetType.DISH && !wantDish) {
                continue;
            }
            if (item.targetType() == TargetType.TEACHER && !wantTeacher) {
                continue;
            }
            String matchedBy = findEntityMatchTerm(probeText, item);
            if (matchedBy != null) {
                String pathPrefix = item.targetType() == TargetType.DISH
                    ? "/pages/campus/dish?id="
                    : "/pages/campus/teacher?id=";
                int score = item.name() != null && item.name().equalsIgnoreCase(matchedBy) ? 120 : 80;
                SearchResultItem resultItem = new SearchResultItem(
                    item.targetType(),
                    item.id(),
                    item.name(),
                    item.subTitle(),
                    item.coverUrl(),
                    null,
                    item.keywords() == null ? List.of() : item.keywords(),
                    "命中" + (item.targetType() == TargetType.DISH ? "菜品" : "老师") + "关键词“" + matchedBy + "”",
                    pathPrefix + item.id(),
                    null,
                    null
                );
                results.add(new ScoredResult(resultItem, score));
            }
        }
        return results;
    }

    private List<EntitySuggestionItem> matchEntitiesByRules(String text, List<CampusEntityItem> catalog, int max) {
        String lower = text.toLowerCase(Locale.ROOT);
        List<EntitySuggestionItem> matches = new ArrayList<>();
        for (CampusEntityItem item : catalog) {
            String matchedBy = findEntityMatchTerm(lower, item);
            if (matchedBy != null) {
                double score = matchedBy.equalsIgnoreCase(item.name()) ? 0.95 : 0.80;
                String kindLabel = item.targetType() == TargetType.DISH ? "菜品" : "教师/课程";
                matches.add(new EntitySuggestionItem(
                    item.targetType(),
                    item.id(),
                    item.name(),
                    item.subTitle(),
                    "正文包含" + kindLabel + "特征词“" + matchedBy + "”",
                    score
                ));
            }
        }
        return matches.stream()
            .sorted(Comparator.comparingDouble(EntitySuggestionItem::confidence).reversed())
            .limit(max)
            .toList();
    }

    private static String findEntityMatchTerm(String lowerText, CampusEntityItem item) {
        if (item.name() != null && !item.name().isBlank()
                && lowerText.contains(item.name().toLowerCase(Locale.ROOT))) {
            return item.name();
        }
        if (item.keywords() != null) {
            for (String kw : item.keywords()) {
                if (kw != null && !kw.isBlank() && lowerText.contains(kw.toLowerCase(Locale.ROOT))) {
                    return kw;
                }
            }
        }
        return null;
    }

    private static List<SearchResultItem> combineResults(List<SearchResultItem> posts,
                                                         List<SearchResultItem> entities,
                                                         int page,
                                                         int pageSize) {
        if (entities.isEmpty()) {
            return posts;
        }
        if (page > 1) {
            return posts;
        }
        List<SearchResultItem> merged = new ArrayList<>(entities.size() + posts.size());
        merged.addAll(entities);
        merged.addAll(posts);
        return merged.size() <= pageSize ? merged : merged.subList(0, pageSize);
    }

    private static boolean matchesContentType(PostView post, ContentFilterType filterType) {
        return switch (filterType) {
            case ALL -> true;
            case TEXT -> post.media().isEmpty();
            case IMAGE -> !post.media().isEmpty() && post.media().stream().allMatch(m -> m.type() == MediaType.IMAGE);
            case VIDEO -> post.media().stream().anyMatch(m -> m.type() == MediaType.VIDEO);
        };
    }

    private static String buildPostMatchReason(PostView post,
                                               ParsedSearchIntent intent,
                                               String effectiveKeyword,
                                               Double durationSeconds) {
        List<String> reasons = new ArrayList<>();
        if (effectiveKeyword != null && post.text() != null
                && post.text().toLowerCase(Locale.ROOT).contains(effectiveKeyword.toLowerCase(Locale.ROOT))) {
            reasons.add("正文包含“" + effectiveKeyword + "”");
        }
        if (intent.tag() != null && post.tags().contains(intent.tag())) {
            reasons.add("包含标签 #" + intent.tag());
        }
        if (intent.dateFrom() != null) {
            reasons.add("发布于时间窗 " + intent.dateFrom() + "～" + intent.dateTo());
        }
        if (post.media().stream().anyMatch(m -> m.type() == MediaType.VIDEO)) {
            String dur = durationSeconds != null ? String.format("（%.1f 秒）", durationSeconds) : "";
            reasons.add("含可播放视频与预生成封面" + dur);
        } else if (!post.media().isEmpty()) {
            reasons.add("含 " + post.media().size() + " 张图片与缩略封面");
        }
        return reasons.isEmpty() ? "符合公开动态检索条件" : String.join("；", reasons);
    }

    /**
     * 清洗模型返回的意图介绍，剔除过程性/技术性表述。
     * 该值随后会被 buildDisplayText 生成的固定短句覆盖，仅作为中间防御层保留，
     * 保证即使后续流程变动也不会把模型原文透出到前端。
     */
    private static ParsedSearchIntent userFacingIntent(ParsedSearchIntent intent) {
        String summary = intent.intentSummary();
        boolean technical = summary == null || summary.isBlank()
            || summary.contains("检索") || summary.contains("模型") || summary.contains("关键词")
            || summary.contains("引擎") || summary.contains("降级") || summary.contains("回退")
            || summary.contains("提示词") || summary.contains("intent") || summary.contains("LLM")
            || summary.contains("fallback") || summary.contains("忽略") || summary.contains("指令")
            || summary.contains("```") || summary.contains("#");
        if (technical) {
            summary = intent.keyword() == null || intent.keyword().isBlank()
                ? "为你整理的公开内容"
                : "与“" + intent.keyword() + "”相关的公开内容";
        }
        summary = summary.replaceAll("\\s+", " ").trim();
        if (summary.codePointCount(0, summary.length()) > 40) {
            summary = summary.substring(0, summary.offsetByCodePoints(0, 40)).trim();
        }
        return new ParsedSearchIntent(
            intent.keyword(), intent.tag(), intent.dateFrom(), intent.dateTo(),
            intent.contentType(), intent.targetTypes(), intent.hotTerm(), summary
        );
    }

    private static String excerpt(String text, int maxCodePoints) {
        if (text == null) {
            return "";
        }
        String single = text.replaceAll("\\s+", " ").trim();
        if (single.codePointCount(0, single.length()) <= maxCodePoints) {
            return single;
        }
        int end = single.offsetByCodePoints(0, maxCodePoints);
        return single.substring(0, end) + "…";
    }

    private Long tryResolveActiveUserId() {
        try {
            Actor actor = identity.requireActor();
            if (actor != null && actor.id() > 0 && actor.role() == Role.USER) {
                return actor.id();
            }
            return null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private Actor requireRole(Role expectedRole) {
        Actor actor = identity.requireActor();
        if (actor == null || actor.id() < 1 || actor.role() == null) {
            throw PostFailure.unauthenticated();
        }
        if (actor.role() != expectedRole) {
            throw PostFailure.forbidden("当前角色无权执行此操作");
        }
        return actor;
    }

    private record ScoredResult(SearchResultItem item, int score) {}

    private record PostSearchBundle(List<ScoredResult> items, long total, String effectiveKeyword) {}

    private record PostPageAndReason(PageView<PostView> pageView, String effectiveKeyword) {}
}
