package edu.szu.moments.media.postcard;

import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.szu.moments.media.postcard.PostcardModels.*;
import edu.szu.moments.posts.IdentityPort;
import org.springframework.jdbc.core.JdbcTemplate;
import edu.szu.moments.posts.PostFilter;
import edu.szu.moments.posts.PostModels.Actor;
import edu.szu.moments.posts.PostModels.PostView;
import edu.szu.moments.posts.PostModels.Role;
import edu.szu.moments.posts.PostService;
import edu.szu.moments.posts.PostFailure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 记忆明信片（M03，第5周）：每北京时间自然周一张，回顾上一自然周。
 * 只依据本人当前有效、已公开的动态；数量/标签/时间来自真实数据；文案由服务端校验；
 * 生成有并发上限与超时，接口不因模型等待而无限阻塞；只本人可查；删除动态后来源失效。
 */
@Service
public class PostcardService {
    private static final Logger LOG = LoggerFactory.getLogger(PostcardService.class);
    static final String STATUS_READY = "READY";
    static final String STATUS_EMPTY = "EMPTY";
    static final String STATUS_GENERATING = "GENERATING";

    private final PostcardRepository repository;
    private final PostcardTextGenerator generator;
    private final PostService postService;
    private final IdentityPort identity;
    private final PostcardProperties properties;
    private final Clock clock;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final AtomicInteger inFlight = new AtomicInteger(0);

    public PostcardService(PostcardRepository repository, PostcardTextGenerator generator,
                           PostService postService, IdentityPort identity,
                           PostcardProperties properties, ObjectMapper json, JdbcTemplate jdbc,
                           @org.springframework.beans.factory.annotation.Qualifier("mediaClock") Clock clock) {
        this.repository = repository;
        this.generator = generator;
        this.postService = postService;
        this.identity = identity;
        this.properties = properties;
        this.json = json;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** 本周首次登录提醒：有新（未读）明信片才 hasNew=true。 */
    public LatestPostcardResponse latest() {
        Actor actor = requireUser();
        ensureCurrentWeekPostcard(actor.id());
        List<PostcardEntity> all = repository.findByUserIdOrderByWeekStartDesc(actor.id());
        for (PostcardEntity e : all) {
            refreshIfSourcesInvalid(actor.id(), e);
        }
        List<PostcardEntity> ready = all.stream()
            .filter(e -> STATUS_READY.equals(e.getStatus()))
            .toList();
        PostcardEntity newest = ready.isEmpty() ? null : ready.getFirst();
        boolean hasNew = newest != null && newest.getReadAt() == null;
        return new LatestPostcardResponse(hasNew, newest == null ? null : toView(newest));
    }

    public PostcardListResponse list() {
        Actor actor = requireUser();
        ensureCurrentWeekPostcard(actor.id());
        for (PostcardEntity e : repository.findByUserIdOrderByWeekStartDesc(actor.id())) {
            refreshIfSourcesInvalid(actor.id(), e);
        }
        List<PostcardView> items = repository.findByUserIdOrderByWeekStartDesc(actor.id()).stream()
            .filter(e -> STATUS_READY.equals(e.getStatus()))
            .map(this::toView)
            .toList();
        return new PostcardListResponse(items);
    }

    @Transactional
    public MarkReadResponse markRead(long postcardId) {
        Actor actor = requireUser();
        PostcardEntity entity = repository.findById(postcardId).orElse(null);
        if (entity == null || entity.getUserId() != actor.id()) {
            throw PostFailure.forbidden("无权访问该明信片");
        }
        entity.markRead(Instant.now(clock));
        repository.save(entity);
        return new MarkReadResponse(true);
    }

    /**
     * 动态删除/隐藏后调用：让引用了该动态的明信片失效，下次查询按真实数据重算，
     * 避免已删除内容继续展示。基于 sourcePostIds 精确匹配，避免误删有效引用。
     */
    @Transactional
    public void onPostsDeleted(long userId, Collection<Long> deletedPostIds) {
        if (deletedPostIds == null || deletedPostIds.isEmpty()) {
            return;
        }
        Set<Long> removed = deletedPostIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        Instant now = Instant.now(clock);
        for (PostcardEntity e : repository.findByUserIdAndStatus(userId, STATUS_READY)) {
            if (containsAny(e.getSourcePostIds(), removed)) {
                e.invalidateAfterSourceDeletion(now);
                repository.save(e);
                LOG.info("明信片 {} 因来源动态删除而失效，待按真实数据重算", e.getId());
            }
        }
    }

    /**
     * 删除动态后缓存同步（不依赖 M02 发事件，完全在 M03 内实现）：
     * 读取前检查 READY 明信片来源动态是否仍为 ACTIVE；若已失效则清空并重新按真实数据生成。
     */
    private void refreshIfSourcesInvalid(long userId, PostcardEntity e) {
        if (e == null || !"READY".equals(e.getStatus())) {
            return;
        }
        Set<Long> ids = parseIds(e.getSourcePostIds());
        if (ids.isEmpty() || sourcesStillActive(ids)) {
            return;
        }
        Instant now = Instant.now(clock);
        e.invalidateAfterSourceDeletion(now);
        repository.save(e);
        WeekWindow window = new WeekWindow(e.getWeekStart(), e.getWeekEnd());
        generateForWeek(userId, window, e);
        LOG.info("明信片 {} 来源动态已删除，已按真实数据重算", e.getId());
    }

    private boolean sourcesStillActive(Set<Long> ids) {
        Integer active = jdbc.queryForObject(
            "SELECT COUNT(*) FROM posts WHERE status = 'ACTIVE' AND id IN ("
                + String.join(",", ids.stream().map(String::valueOf).toList()) + ")",
            Integer.class);
        return active != null && active == ids.size();
    }

    private static Set<Long> parseIds(String csv) {
        Set<Long> out = new java.util.LinkedHashSet<>();
        if (csv == null || csv.isBlank()) return out;
        for (String part : csv.split(",")) {
            try {
                out.add(Long.parseLong(part.trim()));
            } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    /** 确保“上一自然周”的明信片存在；无符合动态则记录 EMPTY；已 READY/EMPTY 不重复生成（幂等）。 */
    private void ensureCurrentWeekPostcard(long userId) {
        WeekWindow window = previousWeek();
        Optional<PostcardEntity> existing = repository.findByUserIdAndWeekStart(userId, window.start());
        if (existing.isPresent() && !STATUS_GENERATING.equals(existing.get().getStatus())) {
            // 若来源已失效（GENERATING 才会重算），READY/EMPTY 均视为稳定结果。
            return;
        }
        if (existing.isPresent() && STATUS_GENERATING.equals(existing.get().getStatus())
                && existing.get().getUpdatedAt() != null
                && Duration.between(existing.get().getUpdatedAt(), Instant.now(clock)).toMillis() < 60_000L) {
            // 近期刚生成过但仍是 GENERATING（例如上次并发失败），避免反复重试。
            return;
        }

        if (!inFlight.compareAndSet(0, 1)) {
            // 并发上限：不排队、不无限等待，接口直接返回，下次再取。
            LOG.info("明信片生成并发已满，本次跳过 userId={}", userId);
            return;
        }
        try {
            generateForWeek(userId, window, existing.orElse(null));
        } finally {
            inFlight.set(0);
        }
    }

    private void generateForWeek(long userId, WeekWindow window, PostcardEntity existing) {
        Instant now = Instant.now(clock);
        PostcardEntity entity = existing != null ? existing : new PostcardEntity(userId, window.start(), window.end(), now);

        // 采集本人上一自然周真实公开动态：直接复用 M02 的 publicList（含可见性过滤）。
        List<SourcePost> sources = collectUserPostsInWindow(userId, window);
        int postCount = sources.size();
        if (postCount == 0) {
            entity.markEmpty(0, now);
            repository.save(entity);
            return;
        }
        List<String> topTags = topTags(sources, properties.getMaxTags());
        PostcardContent content = generator.generate(
            window.start(), window.end(), postCount, topTags, sources, userId);
        String background = pickBackground(window.start());
        String sourceIds = sources.stream().map(s -> Long.toString(s.id())).reduce((a, b) -> a + "," + b).orElse("");
        entity.complete(content.title(), content.body(), postCount, toJsonArray(topTags), background, sourceIds, now);
        repository.save(entity);
    }

    /** 采集窗口：按北京时间自然周过滤 createdAt，遍历本人公开动态分页（最多 200 条有界）。 */
    private List<SourcePost> collectUserPostsInWindow(long userId, WeekWindow window) {
        Instant startUtc = window.start().atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant();
        Instant endUtc = window.end().plusDays(1).atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant();
        List<SourcePost> out = new java.util.ArrayList<>();
        for (int page = 1; page <= 8; page++) {
            var filter = PostFilter.parse(null, null, null, null, (long) userId, page, 25);
            var result = postService.publicList(filter);
            LOG.debug("postcard collect userId={} page={} authorId={} returned={}", userId, page, filter.authorId(), result.items().size());
            if (result.items().isEmpty()) {
                break;
            }
            for (PostView p : result.items()) {
                if (p.createdAt() != null && !p.createdAt().isBefore(startUtc) && p.createdAt().isBefore(endUtc)) {
                    List<String> urls = p.media() == null ? List.of()
                        : p.media().stream().map(m -> m.url()).filter(java.util.Objects::nonNull).toList();
                    out.add(new SourcePost(p.id(), p.text(), p.tags(), p.createdAt(), urls));
                }
            }
            if (result.items().size() < 25) {
                break;
            }
        }
        return out;
    }

    private static List<String> topTags(List<SourcePost> sources, int max) {
        java.util.Map<String, Integer> freq = new java.util.LinkedHashMap<>();
        for (SourcePost p : sources) {
            if (p.tags() == null) continue;
            for (String t : p.tags()) {
                if (t != null && !t.isBlank()) {
                    freq.merge(t, 1, Integer::sum);
                }
            }
        }
        return freq.entrySet().stream()
            .sorted(java.util.Comparator.<java.util.Map.Entry<String, Integer>>comparingInt(java.util.Map.Entry::getValue).reversed()
                .thenComparing(java.util.Map.Entry::getKey))
            .limit(max)
            .map(java.util.Map.Entry::getKey)
            .toList();
    }

    private String toJsonArray(List<String> tags) {
        try {
            return json.writeValueAsString(tags);
        } catch (Exception ex) {
            return "[]";
        }
    }

    private List<String> fromJsonArray(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            JsonNode arr = json.readTree(raw);
            List<String> out = new ArrayList<>();
            arr.forEach(n -> out.add(n.asText()));
            return out;
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static boolean containsAny(String csv, Set<Long> ids) {
        if (csv == null || csv.isBlank()) return false;
        for (String part : csv.split(",")) {
            try {
                if (ids.contains(Long.parseLong(part.trim()))) return true;
            } catch (NumberFormatException ignored) {}
        }
        return false;
    }

    private String pickBackground(LocalDate weekStart) {
        List<String> images = properties.getBackgroundImages();
        if (images == null || images.isEmpty()) return null;
        int idx = Math.abs((int) (weekStart.toEpochDay() % images.size()));
        return images.get(idx);
    }

    private WeekWindow previousWeek() {
        LocalDate today = LocalDate.now(clock.withZone(ZoneId.of("Asia/Shanghai")));
        LocalDate thisMonday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate lastMonday = thisMonday.minusWeeks(1);
        return new WeekWindow(lastMonday, lastMonday.plusDays(6));
    }

    private PostcardView toView(PostcardEntity e) {
        return new PostcardView(
            e.getId(), e.getWeekStart().toString(), e.getWeekEnd().toString(),
            e.getTitle(), e.getBody(), e.getPostCount(), fromJsonArray(e.getTopTags()),
            e.getBackgroundUrl(), e.getReadAt() != null, e.getCreatedAt().toString()
        );
    }

    private Actor requireUser() {
        Actor actor = identity.requireActor();
        if (actor == null || actor.id() < 1 || actor.role() != Role.USER) {
            throw PostFailure.unauthenticated();
        }
        return actor;
    }
}
