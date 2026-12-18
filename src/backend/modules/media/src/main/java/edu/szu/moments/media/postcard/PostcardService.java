package edu.szu.moments.media.postcard;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.szu.moments.media.MediaProperties;
import edu.szu.moments.media.postcard.PostcardModels.*;
import edu.szu.moments.posts.IdentityPort;
import edu.szu.moments.posts.PostFailure;
import edu.szu.moments.posts.PostModels.Actor;
import edu.szu.moments.posts.PostModels.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 记忆明信片（M03，第5周及整改）：每北京时间自然周一张，回顾上一自然周。
 * 只依据本人当前有效、已公开的动态：公开可见性规则与 M02 公开查询一致（动态 ACTIVE、作者 ACTIVE、
 * 预约未隐藏且已到公开时间）；预约动态按实际公开时间归属自然周；总数/标签由数据库独立统计，
 * 模型素材仅为有界采样，不把采样数量当总数；文案由服务端校验；生成有并发上限与超时；
 * 只本人可查；来源删除、隐藏、作者禁用或改期后读取时自动失效并按真实数据重算。
 */
@Service
public class PostcardService {
    private static final Logger LOG = LoggerFactory.getLogger(PostcardService.class);
    static final String STATUS_READY = "READY";
    static final String STATUS_EMPTY = "EMPTY";
    static final String STATUS_GENERATING = "GENERATING";
    /** 超过该时长仍为 GENERATING 视为上次生成异常中断，可由后续请求原子接管重试。 */
    static final long GENERATION_STALE_MS = 60_000L;
    /** 与 V16 迁移 source_post_ids VARCHAR(1024) 一致，按完整 ID 累加，避免超长写库失败。 */
    private static final int MAX_SOURCE_IDS_LENGTH = 1024;

    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    /**
     * 公开可见性规则（与 M02 DatabasePublicPostQuery.VISIBILITY 一致）：
     * 动态 ACTIVE、作者 ACTIVE；普通动态/求助动态必须存在预约记录且未隐藏；预约发布时间不晚于当前时间。
     * 参数顺序：第一条占位符为当前时间 now。
     */
    private static final String VISIBILITY = """
        p.status = 'ACTIVE'
        AND EXISTS (SELECT 1 FROM users u WHERE u.id = p.author_id AND u.status = 'ACTIVE')
        AND ((a.id IS NULL AND p.kind NOT IN ('HELP_WANTED', 'LOST_FOUND'))
             OR (a.id IS NOT NULL AND a.visibility_status <> 'HIDDEN' AND a.publish_at <= ?))
        """;
    /** 实际公开时间：预约动态取 publish_at 与 created_at 中较晚者；普通动态取 created_at。 */
    private static final String PUBLIC_AT = "CASE WHEN a.id IS NOT NULL AND a.publish_at > p.created_at "
        + "THEN a.publish_at ELSE p.created_at END";
    private static final String FROM_POSTS = " FROM posts p LEFT JOIN appointments a ON a.post_id = p.id WHERE ";

    /** 背景图作者与许可说明（来源：Wikimedia Commons，详见 specs/contracts/postcard-backgrounds.md）。 */
    private static final Map<String, String> BACKGROUND_CREDITS = Map.of(
        "szu-library.jpg", "深圳大学粤海校区汇典楼图书馆；摄影：写意人生；CC BY-SA 4.0；Wikimedia Commons",
        "szu-wenshan-lake.jpg", "深圳大学文山湖；摄影：Jauhnn；公有领域；Wikimedia Commons",
        "szu-humanities.jpg", "深圳大学粤海校区人文学院及校园草坪；摄影：NAN LIU；CC BY-SA 2.0；Wikimedia Commons"
    );

    private final PostcardRepository repository;
    private final PostcardTextGenerator generator;
    private final IdentityPort identity;
    private final PostcardProperties properties;
    private final MediaProperties mediaProperties;
    private final Clock clock;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final AtomicInteger inFlight = new AtomicInteger(0);

    public PostcardService(PostcardRepository repository, PostcardTextGenerator generator,
                           IdentityPort identity, PostcardProperties properties,
                           MediaProperties mediaProperties, ObjectMapper json, JdbcTemplate jdbc,
                           @org.springframework.beans.factory.annotation.Qualifier("mediaClock") Clock clock) {
        this.repository = repository;
        this.generator = generator;
        this.identity = identity;
        this.properties = properties;
        this.mediaProperties = mediaProperties;
        this.json = json;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * 本次回顾周期（上一自然周）的首次登录提醒：只针对该周明信片。
     * 只有该周 READY 且未读才 hasNew=true；更早周次的未读卡不会触发提醒（仍在历史列表展示）。
     * 该周正在生成（可能是其他并发请求）时返回 generating=true，不重复调用模型。
     */
    public LatestPostcardResponse latest() {
        Actor actor = requireUser();
        ensureCurrentWeekPostcard(actor.id());
        WeekWindow window = previousWeek();
        PostcardEntity current = repository.findByUserIdAndWeekStart(actor.id(), window.start()).orElse(null);
        if (current != null) {
            refreshOrResume(actor.id(), current);
            current = repository.findById(current.getId()).orElse(current);
        }
        if (current == null) {
            return new LatestPostcardResponse(false, null, false);
        }
        if (STATUS_GENERATING.equals(current.getStatus())) {
            return new LatestPostcardResponse(false, null, true);
        }
        if (!STATUS_READY.equals(current.getStatus())) {
            // EMPTY：本次回顾周期没有可展示内容，不提示旧卡。
            return new LatestPostcardResponse(false, null, false);
        }
        boolean unread = current.getReadAt() == null;
        return new LatestPostcardResponse(unread, toView(current), false);
    }

    /** 历史列表：全部 READY 明信片（含更早周次未读卡）；读取时按完整公开可见性校验失效来源。 */
    public PostcardListResponse list() {
        Actor actor = requireUser();
        ensureCurrentWeekPostcard(actor.id());
        List<PostcardEntity> all = repository.findByUserIdOrderByWeekStartDesc(actor.id());
        for (PostcardEntity e : all) {
            refreshOrResume(actor.id(), e);
        }
        // 并发下可能已有请求完成重算，重新读取保证返回持久化后的真实状态。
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
     * 读取时按当前状态分派：READY 做来源失效检查；GENERATING 若已超时则原子接管重算。
     * 覆盖历史周次卡片，避免删除动态钩子、生成异常或并发名额不足把卡片永久留在 GENERATING。
     */
    private void refreshOrResume(long userId, PostcardEntity e) {
        if (e == null) {
            return;
        }
        if (STATUS_READY.equals(e.getStatus())) {
            refreshIfSourcesInvalid(userId, e);
        } else if (STATUS_GENERATING.equals(e.getStatus())) {
            resumeStaleGeneration(userId, e);
        }
    }

    /** 超时遗留的 GENERATING：仅原子接管成功的请求可以重算，同一张卡不会被重复生成。 */
    private void resumeStaleGeneration(long userId, PostcardEntity e) {
        Instant now = Instant.now(clock);
        Instant staleBefore = now.minusMillis(GENERATION_STALE_MS);
        if (e.getUpdatedAt() == null || e.getUpdatedAt().isAfter(staleBefore)) {
            return; // 其他请求正在生成，直接返回生成中状态
        }
        if (!tryAcquireGeneration()) {
            LOG.info("明信片 {} 待重算但生成并发已满，留待稍后接管", e.getId());
            return;
        }
        try {
            if (repository.reclaimStaleGeneration(e.getId(), now, staleBefore) != 1) {
                return;
            }
            PostcardEntity claimed = repository.findById(e.getId()).orElse(null);
            if (claimed == null) {
                return;
            }
            try {
                generateForWeek(userId, new WeekWindow(e.getWeekStart(), e.getWeekEnd()), claimed);
            } catch (RuntimeException ex) {
                releaseClaimForRetry(claimed.getId(), now);
                throw ex;
            }
        } finally {
            inFlight.decrementAndGet();
        }
    }

    /**
     * 读取前检查 READY 明信片来源动态是否仍满足完整公开可见性规则（含作者状态、预约隐藏/公开时间）
     * 且仍归属该自然周；若已失效则以唯一状态迁移（READY→GENERATING）取得重算资格，
     * 并发读取时只有一个请求调用模型，其余返回持久化后的生成中状态。
     */
    private void refreshIfSourcesInvalid(long userId, PostcardEntity e) {
        if (e == null || !STATUS_READY.equals(e.getStatus())) {
            return;
        }
        Set<Long> ids = parseIds(e.getSourcePostIds());
        if (ids.isEmpty()) {
            return;
        }
        Instant now = Instant.now(clock);
        WeekWindow window = new WeekWindow(e.getWeekStart(), e.getWeekEnd());
        // 不仅校验采样来源，还比对真实总数：未进入采样的动态被删除/隐藏也会导致总数变化。
        long currentTotal = countPublicPostsInWindow(userId, window, now);
        if (currentTotal > 0 && currentTotal == e.getPostCount()
                && sourcesStillPublicInWindow(ids, window, now)) {
            return;
        }
        // 原子状态迁移：同一份 READY 快照只有一个请求能从 READY 转为 GENERATING 并重算。
        int claimed = repository.claimReadyForRegeneration(
            e.getId(), "这一周的校园", now, e.getUpdatedAt());
        if (claimed != 1) {
            return;
        }
        if (!tryAcquireGeneration()) {
            // 已取得状态迁移但拿不到生成名额：把 updatedAt 调早，让下一次读取可立即接管，不留 60s 空窗。
            releaseClaimForRetry(e.getId(), now);
            LOG.info("明信片 {} 来源已失效但生成并发已满，留待稍后重算", e.getId());
            return;
        }
        try {
            PostcardEntity fresh = repository.findById(e.getId()).orElse(null);
            if (fresh != null) {
                generateForWeek(userId, window, fresh);
            }
        } catch (RuntimeException ex) {
            releaseClaimForRetry(e.getId(), now);
            throw ex;
        } finally {
            inFlight.decrementAndGet();
        }
        LOG.info("明信片 {} 来源动态已失效（删除/隐藏/作者禁用/改期），已按真实数据重算", e.getId());
    }

    /** 复用同一公开可见性规则与自然周归属检查来源集合是否全部仍有效。 */
    private boolean sourcesStillPublicInWindow(Set<Long> ids, WeekWindow window, Instant now) {
        if (ids.isEmpty()) {
            return true;
        }
        Instant startUtc = window.start().atStartOfDay(BEIJING).toInstant();
        Instant endUtc = window.end().plusDays(1).atStartOfDay(BEIJING).toInstant();
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        String sql = "SELECT COUNT(*) " + FROM_POSTS + VISIBILITY
            + " AND p.id IN (" + placeholders + ") AND " + PUBLIC_AT + " >= ? AND " + PUBLIC_AT + " < ?";
        List<Object> args = new ArrayList<>();
        args.add(Timestamp.from(now));
        args.addAll(ids);
        args.add(Timestamp.from(startUtc));
        args.add(Timestamp.from(endUtc));
        Long count = jdbc.queryForObject(sql, Long.class, args.toArray());
        return count != null && count == ids.size();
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

    /**
     * 确保“上一自然周”的明信片存在；无符合动态则记录 EMPTY；已 READY/EMPTY 不重复生成（幂等）。
     * 首次并发读取时先按“用户＋自然周”唯一键原子插入 GENERATING 占位取得生成资格：
     * 只有一个请求调用模型，其他请求直接返回已有结果或生成中状态，绝不因唯一键冲突返回 409。
     */
    private void ensureCurrentWeekPostcard(long userId) {
        WeekWindow window = previousWeek();
        Instant now = Instant.now(clock);
        PostcardEntity existing = repository.findByUserIdAndWeekStart(userId, window.start()).orElse(null);
        if (existing != null) {
            if (!STATUS_GENERATING.equals(existing.getStatus())) {
                // READY / EMPTY 均视为稳定结果（来源失效由 refreshIfSourcesInvalid 单独处理）。
                return;
            }
            if (existing.getUpdatedAt() == null
                    || existing.getUpdatedAt().isAfter(now.minusMillis(GENERATION_STALE_MS))) {
                // 已有请求正在生成：直接返回生成中状态，不重复调用模型。
                return;
            }
            // 超时遗留的 GENERATING：仅原子接管成功的请求可以重试（含历史周次）。
            resumeStaleGeneration(userId, existing);
            return;
        }

        if (!tryAcquireGeneration()) {
            // 并发上限：不排队、不无限等待，接口直接返回，下次再取。
            LOG.info("明信片生成并发已满，本次跳过 userId={}", userId);
            return;
        }
        try {
            PostcardEntity created;
            try {
                created = repository.saveAndFlush(new PostcardEntity(userId, window.start(), window.end(), now));
            } catch (DataIntegrityViolationException duplicate) {
                // 另一个请求已先取得本周生成资格：不发模型，返回已有结果或生成中状态。
                return;
            }
            try {
                generateForWeek(userId, window, created);
            } catch (RuntimeException ex) {
                releaseClaimForRetry(created.getId(), now);
                throw ex;
            }
        } finally {
            inFlight.decrementAndGet();
        }
    }

    /** 生成异常中断时把占位标记为可立即重试（保留 GENERATING，updated_at 调到 stale 之前）。 */
    private void releaseClaimForRetry(long id, Instant now) {
        try {
            repository.findById(id).ifPresent(e -> {
                if (STATUS_GENERATING.equals(e.getStatus())) {
                    e.invalidateAfterSourceDeletion(now.minusMillis(GENERATION_STALE_MS + 1000L));
                    repository.save(e);
                }
            });
        } catch (Exception ignored) {
            // 清除失败时留待 stale 超时后正常接管
        }
    }

    /** 非阻塞获取生成名额；达到 maxConcurrentGenerations 时返回 false，不排队。 */
    private boolean tryAcquireGeneration() {
        int limit = Math.max(1, properties.getMaxConcurrentGenerations());
        int current;
        do {
            current = inFlight.get();
            if (current >= limit) {
                return false;
            }
        } while (!inFlight.compareAndSet(current, current + 1));
        return true;
    }

    private void generateForWeek(long userId, WeekWindow window, PostcardEntity existing) {
        Instant now = Instant.now(clock);
        PostcardEntity entity = existing != null ? existing : new PostcardEntity(userId, window.start(), window.end(), now);

        // 先按作者与上一自然周实际公开时间做数据库统计，总数独立 COUNT，不受采样条数上限影响。
        long total = countPublicPostsInWindow(userId, window, now);
        if (total <= 0) {
            entity.markEmpty(0, now);
            repository.save(entity);
            return;
        }
        int postCount = (int) Math.min(Integer.MAX_VALUE, total);
        List<String> topTags = topPublicTagsInWindow(userId, window, now, Math.max(1, properties.getMaxTags()));
        List<SourcePost> sources = samplePublicPostsInWindow(userId, window, now,
            Math.max(1, properties.getSourceSampleLimit()));
        PostcardContent content = generator.generate(
            window.start(), window.end(), postCount, topTags, sources, userId);
        String background = pickBackground(window.start());
        entity.complete(content.title(), content.body(), postCount, toJsonArray(topTags), background,
            boundedSourceIds(sources), now);
        repository.save(entity);
    }

    /** 按完整 ID 累加并受列长约束：采样上限调大也不会因写库失败把卡片永久留在 GENERATING。 */
    private static String boundedSourceIds(List<SourcePost> sources) {
        StringBuilder sb = new StringBuilder();
        for (SourcePost s : sources) {
            String id = Long.toString(s.id());
            int extra = id.length() + (sb.isEmpty() ? 0 : 1);
            if (sb.length() + extra > MAX_SOURCE_IDS_LENGTH) {
                break;
            }
            if (!sb.isEmpty()) {
                sb.append(',');
            }
            sb.append(id);
        }
        return sb.toString();
    }

    /** 真实公开动态总数：独立 COUNT，绝不把模型采样条数当总数。 */
    private long countPublicPostsInWindow(long userId, WeekWindow window, Instant now) {
        Instant startUtc = window.start().atStartOfDay(BEIJING).toInstant();
        Instant endUtc = window.end().plusDays(1).atStartOfDay(BEIJING).toInstant();
        String sql = "SELECT COUNT(*) " + FROM_POSTS + VISIBILITY
            + " AND p.author_id = ? AND " + PUBLIC_AT + " >= ? AND " + PUBLIC_AT + " < ?";
        Long total = jdbc.queryForObject(sql, Long.class,
            Timestamp.from(now), userId, Timestamp.from(startUtc), Timestamp.from(endUtc));
        return total == null ? 0L : total;
    }

    /** 真实高频标签：对窗口内全部符合条件的动态做数据库聚合，不依赖采样。 */
    private List<String> topPublicTagsInWindow(long userId, WeekWindow window, Instant now, int maxTags) {
        Instant startUtc = window.start().atStartOfDay(BEIJING).toInstant();
        Instant endUtc = window.end().plusDays(1).atStartOfDay(BEIJING).toInstant();
        String sql = "SELECT t.name, COUNT(*) AS freq "
            + "FROM posts p LEFT JOIN appointments a ON a.post_id = p.id "
            + "JOIN post_tags pt ON pt.post_id = p.id JOIN tags t ON t.id = pt.tag_id WHERE "
            + VISIBILITY + " AND p.author_id = ? AND " + PUBLIC_AT + " >= ? AND " + PUBLIC_AT + " < ? "
            + "GROUP BY t.name ORDER BY freq DESC, t.name ASC LIMIT ?";
        return jdbc.query(sql, (rs, row) -> rs.getString(1),
            Timestamp.from(now), userId, Timestamp.from(startUtc), Timestamp.from(endUtc), maxTags);
    }

    /** 仅用于模型文字素材的有界采样（按实际公开时间倒序取最近 N 条），不代表总数。 */
    private List<SourcePost> samplePublicPostsInWindow(long userId, WeekWindow window, Instant now, int limit) {
        Instant startUtc = window.start().atStartOfDay(BEIJING).toInstant();
        Instant endUtc = window.end().plusDays(1).atStartOfDay(BEIJING).toInstant();
        String sql = "SELECT p.id, p.text, " + PUBLIC_AT + " AS public_at " + FROM_POSTS + VISIBILITY
            + " AND p.author_id = ? AND " + PUBLIC_AT + " >= ? AND " + PUBLIC_AT + " < ? "
            + "ORDER BY public_at DESC, p.id DESC LIMIT ?";
        List<SampledPost> sampled = jdbc.query(sql,
            (rs, row) -> new SampledPost(rs.getLong(1), rs.getString(2), rs.getTimestamp(3).toInstant()),
            Timestamp.from(now), userId, Timestamp.from(startUtc), Timestamp.from(endUtc), limit);
        if (sampled.isEmpty()) {
            return List.of();
        }
        List<Long> ids = sampled.stream().map(SampledPost::id).toList();
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        Object[] idArgs = ids.toArray();

        Map<Long, List<String>> tagMap = new HashMap<>();
        jdbc.query("SELECT pt.post_id, t.name FROM post_tags pt JOIN tags t ON t.id = pt.tag_id "
                + "WHERE pt.post_id IN (" + placeholders + ") ORDER BY pt.post_id ASC, t.name ASC",
            (org.springframework.jdbc.core.RowCallbackHandler) rs ->
                tagMap.computeIfAbsent(rs.getLong(1), ignored -> new ArrayList<>()).add(rs.getString(2)), idArgs);

        Map<Long, List<String>> mediaMap = new HashMap<>();
        jdbc.query("SELECT m.post_id, m.id FROM media m WHERE m.status = 'ACTIVE' AND m.post_id IN ("
                + placeholders + ") ORDER BY m.post_id ASC, m.sort_order ASC, m.id ASC",
            (org.springframework.jdbc.core.RowCallbackHandler) rs ->
                mediaMap.computeIfAbsent(rs.getLong(1), ignored -> new ArrayList<>())
                    .add(mediaProperties.contentUrl(rs.getLong(2))), idArgs);

        return sampled.stream().map(p -> new SourcePost(
            p.id(), p.text(), List.copyOf(tagMap.getOrDefault(p.id(), List.of())), p.publicAt(),
            List.copyOf(mediaMap.getOrDefault(p.id(), List.of())))).toList();
    }

    private record SampledPost(long id, String text, Instant publicAt) {}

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

    private String backgroundCredit(String url) {
        if (url == null || url.isBlank()) return null;
        int query = url.indexOf("name=");
        String name;
        if (query >= 0) {
            name = url.substring(query + 5);
            int amp = name.indexOf('&');
            if (amp >= 0) name = name.substring(0, amp);
        } else {
            name = url.substring(url.lastIndexOf('/') + 1);
        }
        return BACKGROUND_CREDITS.get(name);
    }

    private WeekWindow previousWeek() {
        LocalDate today = LocalDate.now(clock.withZone(BEIJING));
        LocalDate thisMonday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate lastMonday = thisMonday.minusWeeks(1);
        return new WeekWindow(lastMonday, lastMonday.plusDays(6));
    }

    private PostcardView toView(PostcardEntity e) {
        return new PostcardView(
            e.getId(), e.getWeekStart().toString(), e.getWeekEnd().toString(),
            e.getTitle(), e.getBody(), e.getPostCount(), fromJsonArray(e.getTopTags()),
            e.getBackgroundUrl(), backgroundCredit(e.getBackgroundUrl()),
            e.getReadAt() != null, e.getCreatedAt().toString()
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
