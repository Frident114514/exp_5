package edu.szu.moments.media.search;

import java.util.*;

import edu.szu.moments.media.MediaFailure;
import edu.szu.moments.media.MediaModels.MediaSummaryView;
import edu.szu.moments.media.MediaService;
import edu.szu.moments.media.search.LlmGatewayClient.LlmOutcome;
import edu.szu.moments.media.search.SearchModels.*;
import edu.szu.moments.posts.IdentityPort;
import edu.szu.moments.posts.PostFailure;
import edu.szu.moments.posts.PostFilter;
import edu.szu.moments.posts.PostModels.*;
import edu.szu.moments.posts.PostService;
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
    private static final String MODE_LLM = "LLM";
    private static final String MODE_FALLBACK = "FALLBACK_KEYWORD";

    private final PostService postService;
    private final MediaService mediaService;
    private final IdentityPort identity;
    private final CampusEntityCatalogPort entityCatalog;
    private final LlmGatewayClient llmClient;
    private final RuleBasedQueryParser ruleParser;
    private final HotSearchStore hotSearchStore;
    private final SearchProperties properties;

    public SiteSearchService(PostService postService,
                             MediaService mediaService,
                             IdentityPort identity,
                             CampusEntityCatalogPort entityCatalog,
                             LlmGatewayClient llmClient,
                             RuleBasedQueryParser ruleParser,
                             HotSearchStore hotSearchStore,
                             SearchProperties properties) {
        this.postService = postService;
        this.mediaService = mediaService;
        this.identity = identity;
        this.entityCatalog = entityCatalog;
        this.llmClient = llmClient;
        this.ruleParser = ruleParser;
        this.hotSearchStore = hotSearchStore;
        this.properties = properties;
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

        Long activeUserId = tryResolveActiveUserId();
        LlmOutcome<ParsedSearchIntent> llmOutcome = llmClient.parseNaturalQuery(
            rawQuery,
            request.targetTypes(),
            request.contentType(),
            activeUserId
        );

        String engineMode;
        String fallbackReason;
        ParsedSearchIntent intent;
        if (llmOutcome.succeeded() && llmOutcome.value() != null) {
            engineMode = MODE_LLM;
            fallbackReason = null;
            intent = llmOutcome.value();
        } else {
            engineMode = MODE_FALLBACK;
            fallbackReason = llmOutcome.fallbackReason();
            intent = ruleParser.parse(rawQuery, request.targetTypes(), request.contentType());
        }

        List<SearchResultItem> postResults = List.of();
        long postTotal = 0L;
        if (intent.targetTypes().contains(TargetType.POST)) {
            PostSearchBundle bundle = searchPostsViaM02(intent, page, pageSize);
            postResults = bundle.items();
            postTotal = bundle.total();
        }

        List<SearchResultItem> entityResults = searchCampusEntities(intent, rawQuery);
        List<SearchResultItem> combined = combineResults(postResults, entityResults, page, pageSize);
        long total = postTotal + entityResults.size();

        boolean empty = combined.isEmpty();
        String emptyMessage = empty
            ? "未找到符合条件的公开动态或校园内容，建议更换关键词或放宽日期/类型筛选"
            : null;

        // 只有真实命中公开结果且为已登录普通用户时才记录核心短关键词至热搜，防止零命中刷词或泄露长句
        if (!empty && activeUserId != null && intent.hotTerm() != null) {
            hotSearchStore.recordSearch(activeUserId, intent.hotTerm());
        }

        return new NaturalSearchResponse(
            rawQuery,
            engineMode,
            fallbackReason,
            intent,
            combined,
            page,
            pageSize,
            total,
            empty,
            emptyMessage
        );
    }

    public HotSearchResponse hotSearches() {
        return hotSearchStore.topHotSearches();
    }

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

    private PostSearchBundle searchPostsViaM02(ParsedSearchIntent intent, int page, int pageSize) {
        boolean needContentTypeFilter = intent.contentType() != null && intent.contentType() != ContentFilterType.ALL;
        int queryPage = needContentTypeFilter ? 1 : page;
        int querySize = needContentTypeFilter ? 50 : pageSize;

        PostPageAndReason queried = executeM02Query(intent, queryPage, querySize);
        List<PostView> candidates = queried.pageView().items();
        long rawTotal = queried.pageView().total();

        List<PostView> filtered = needContentTypeFilter
            ? candidates.stream().filter(p -> matchesContentType(p, intent.contentType())).toList()
            : candidates;

        List<PostView> sliced;
        long total;
        if (needContentTypeFilter) {
            total = filtered.size();
            int fromIdx = (page - 1) * pageSize;
            sliced = fromIdx >= filtered.size()
                ? List.of()
                : filtered.subList(fromIdx, Math.min(filtered.size(), fromIdx + pageSize));
        } else {
            total = rawTotal;
            sliced = filtered;
        }

        if (sliced.isEmpty()) {
            return new PostSearchBundle(List.of(), total);
        }

        // 批量读取封面与缓存视频时长（绝不下载完整视频）
        List<Long> mediaIds = sliced.stream()
            .flatMap(p -> p.media().stream())
            .map(MediaView::id)
            .distinct()
            .toList();
        Map<Long, MediaSummaryView> summaryById = new HashMap<>();
        for (MediaSummaryView s : mediaService.getPublishedSummaries(mediaIds)) {
            summaryById.put(s.id(), s);
        }

        List<SearchResultItem> items = new ArrayList<>(sliced.size());
        for (PostView post : sliced) {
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
            String reason = buildPostMatchReason(post, intent, queried.effectiveKeyword(), durationSeconds);
            items.add(new SearchResultItem(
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
            ));
        }
        return new PostSearchBundle(items, total);
    }

    private PostPageAndReason executeM02Query(ParsedSearchIntent intent, int page, int pageSize) {
        String kw = intent.keyword();
        PostFilter primary = safeParseFilter(intent.dateFrom(), intent.dateTo(), intent.tag(), kw, page, pageSize);
        PageView<PostView> result = postService.publicList(primary);
        if (!result.items().isEmpty() || kw == null || !kw.contains(" ")) {
            return new PostPageAndReason(result, kw);
        }
        // 多词空格查询未命中整串时，自动回退按最长核心词再次调用 M02 publicList，提高召回率
        String longestToken = Arrays.stream(kw.split("\\s+"))
            .filter(t -> !t.isBlank())
            .max(Comparator.comparingInt(String::length))
            .orElse(null);
        if (longestToken != null && !longestToken.equals(kw)) {
            PostFilter retry = safeParseFilter(intent.dateFrom(), intent.dateTo(), intent.tag(), longestToken, page, pageSize);
            PageView<PostView> retried = postService.publicList(retry);
            if (!retried.items().isEmpty()) {
                return new PostPageAndReason(retried, longestToken);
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

    private List<SearchResultItem> searchCampusEntities(ParsedSearchIntent intent, String rawQuery) {
        boolean wantDish = intent.targetTypes().contains(TargetType.DISH);
        boolean wantTeacher = intent.targetTypes().contains(TargetType.TEACHER);
        if (!wantDish && !wantTeacher) {
            return List.of();
        }
        String probeText = ((intent.keyword() != null ? intent.keyword() + " " : "") + rawQuery).toLowerCase(Locale.ROOT);
        List<SearchResultItem> results = new ArrayList<>();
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
                results.add(new SearchResultItem(
                    item.targetType(),
                    item.id(),
                    item.name(),
                    item.subTitle(),
                    item.coverUrl(),
                    null,
                    item.keywords() == null ? List.of() : item.keywords(),
                    "命中" + (item.targetType() == TargetType.DISH ? "菜品" : "教师") + "关键词“" + matchedBy + "”",
                    pathPrefix + item.id(),
                    null,
                    null
                ));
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

    private record PostSearchBundle(List<SearchResultItem> items, long total) {}

    private record PostPageAndReason(PageView<PostView> pageView, String effectiveKeyword) {}
}
