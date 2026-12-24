package edu.szu.moments.interaction;

import static edu.szu.moments.interaction.CampusModels.*;
import static edu.szu.moments.posts.PostModels.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import edu.szu.moments.posts.IdentityPort;
import edu.szu.moments.posts.RankingDemo;
import edu.szu.moments.posts.MediaPort;
import edu.szu.moments.posts.PostAccess;
import edu.szu.moments.posts.PostFailure;
import edu.szu.moments.posts.PostModels.Actor;
import edu.szu.moments.posts.PostModels.MediaCandidate;
import edu.szu.moments.posts.PostModels.MediaStatus;
import edu.szu.moments.posts.PostModels.MediaType;
import edu.szu.moments.posts.PostModels.PostState;
import edu.szu.moments.posts.PostModels.Role;
import edu.szu.moments.posts.NotificationPort;

/** M04 campus interactions, moderation, and ranking calculations. */
@Service
@Transactional(readOnly = true)
public class CampusRankingService {
    static final int MINIMUM_RATERS = 5;
    private static final int CANDIDATE_BATCH = 100;
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    private final JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private edu.szu.moments.posts.SensitiveWordPort words;
    private final IdentityPort identity;
    private final MediaPort media;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DishImages dishImages;
    private final PostAccess posts;
    private final CampusRankingPostPort postPort;
    private final Clock clock;
    private final CampusRankingSchema schema;
    private final org.springframework.context.ApplicationEventPublisher events;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private NotificationPort notifications;

    public CampusRankingService(JdbcTemplate jdbc, IdentityPort identity, MediaPort media, PostAccess posts,
                                ObjectProvider<CampusRankingPostPort> postPort,
                                @Qualifier("interactionClock") Clock interactionClock,
                                CampusRankingSchema schema,
                                org.springframework.context.ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.identity = identity;
        this.media = media;
        this.posts = posts;
        this.postPort = postPort.getIfAvailable();
        this.clock = interactionClock;
        this.schema = schema;
        this.events = events;
    }

    // The actor lock serializes retries. Avoid gap locks on absent keys for different actors.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LikeResult likePost(long postId, boolean active) {
        requireSchema();
        InteractionPage.requirePostId(postId);
        Actor actor = requireUser();
        identity.lockActiveActor(actor);
        PostState post = posts.lockVisibleForInteraction(postId);
        if (post.authorId() == actor.id()) {
            throw PostFailure.forbidden("不能点赞本人动态");
        }

        Instant now = clock.instant();
        List<Boolean> current = jdbc.query("SELECT active FROM post_likes WHERE post_id=? AND user_id=? FOR UPDATE",
            (rs, row) -> rs.getBoolean(1), postId, actor.id());
        boolean wasActive = !current.isEmpty() && current.getFirst();
        if (wasActive == active) {
            return new LikeResult(active);
        }
        if (!active && current.isEmpty()) {
            return new LikeResult(false);
        }
        jdbc.update("INSERT INTO post_likes(post_id,user_id,active,active_since,updated_at) VALUES (?,?,?,?,?) "
                + "ON DUPLICATE KEY UPDATE active=VALUES(active), "
                + "active_since=IF(VALUES(active),VALUES(updated_at),NULL), updated_at=VALUES(updated_at)",
            postId, actor.id(), active, active ? Timestamp.from(now) : null, Timestamp.from(now));
        jdbc.update("INSERT INTO post_like_events(post_id,user_id,active,occurred_at) VALUES (?,?,?,?)",
            postId, actor.id(), active, Timestamp.from(now));
        if (active && notifications != null) {
            notifications.recordPostInteraction(post.authorId(), actor.id(), postId, "POST_LIKE");
        }
        events.publishEvent(new edu.szu.moments.posts.UserActivity(actor.id(), now));
        return new LikeResult(active);
    }

    public WeeklyRanking currentWeeklyRanking() {
        requireSchema();
        LocalDate start = currentWeekStart();
        return weeklyRanking(start, true);
    }

    public WeeklyRanking weeklyRanking(LocalDate weekStart) {
        requireSchema();
        requireMonday(weekStart);
        LocalDate current = currentWeekStart();
        if (weekStart.isAfter(current)) {
            throw PostFailure.invalid("不能查询未来周榜");
        }
        return weeklyRanking(weekStart, weekStart.equals(current));
    }

    @Transactional
    public void captureWeek(LocalDate weekStart) {
        if (!schema.available()) return;
        requireMonday(weekStart);
        Instant end = weekStart.plusWeeks(1).atStartOfDay(BEIJING).toInstant();
        if (end.isAfter(clock.instant())) {
            throw PostFailure.invalid("只能封存已经结束的周榜");
        }
        try {
            jdbc.update("INSERT INTO weekly_post_ranking_periods(week_start,captured_at) VALUES (?,?)",
                java.sql.Date.valueOf(weekStart), Timestamp.from(clock.instant()));
        } catch (DuplicateKeyException alreadyCaptured) {
            return;
        }
        Instant start = weekStart.atStartOfDay(BEIJING).toInstant();
        List<WeeklyScore> items = topWeeklyScores(start, end);
        int rank = 1;
        for (WeeklyScore item : items) {
            jdbc.update("INSERT INTO weekly_post_ranking_items(week_start,position,post_id,score) VALUES (?,?,?,?)",
                java.sql.Date.valueOf(weekStart), rank++, item.postId(), item.score());
        }
    }

    @Transactional
    public EntityState submit(Submission submission) {
        requireSchema();
        Actor actor = requireUser();
        identity.lockActiveActor(actor);
        updateEntryImage(submission, actor.id(), null);
        Instant now = clock.instant();
        jdbc.update("INSERT INTO campus_entities(type,name,campus,cafeteria,floor,department,image_url,"
                + "location_description,status,submitted_by,created_at,updated_at) "
                + "VALUES (?,?,?,?,?,?,?,?, 'PENDING',?,?,?)",
            submission.type().name(), submission.name(), submission.campus(), submission.cafeteria(),
            submission.floor(), submission.department(), submission.imageUrl(), submission.locationDescription(),
            actor.id(), Timestamp.from(now), Timestamp.from(now));
        long id = Objects.requireNonNull(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class));
        events.publishEvent(new edu.szu.moments.posts.UserActivity(actor.id(), now));
        return new EntityState(id, Status.PENDING);
    }

    @Transactional
    public EntityState revise(long id, Submission submission) {
        requireSchema();
        requirePositiveId(id);
        Actor actor = requireUser();
        identity.lockActiveActor(actor);
        EntityRow existing = entity(id, true).orElseThrow(PostFailure::missing);
        if (existing.submittedBy() != actor.id()) {
            throw PostFailure.forbidden("只能修订本人提交的条目");
        }
        if (existing.status() != Status.REJECTED) {
            throw PostFailure.conflict("只有被拒绝的条目可以修订");
        }
        updateEntryImage(submission, actor.id(), existing);
        Instant now = clock.instant();
        jdbc.update("UPDATE campus_entities SET type=?,name=?,campus=?,cafeteria=?,floor=?,department=?,"
                + "image_url=?,location_description=?,status='PENDING',reviewed_by=NULL,review_reason=NULL,"
                + "reviewed_at=NULL,updated_at=? WHERE id=?",
            submission.type().name(), submission.name(), submission.campus(), submission.cafeteria(),
            submission.floor(), submission.department(), submission.imageUrl(), submission.locationDescription(),
            Timestamp.from(now), id);
        events.publishEvent(new edu.szu.moments.posts.UserActivity(actor.id(), now));
        return new EntityState(id, Status.PENDING);
    }

    public PageView<Entry> listEntities(Type type, int page, int pageSize) {
        requireSchema();
        int offset = pageOffset(page, pageSize);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM campus_entities WHERE status='APPROVED' AND type=?",
            Long.class, type.name());
        List<EntityRow> rows = jdbc.query("SELECT * FROM campus_entities WHERE status='APPROVED' AND type=? "
                + "ORDER BY id LIMIT ? OFFSET ?", (rs, row) -> entityRow(rs), type.name(), pageSize, offset);
        return new PageView<>(entries(rows), page, pageSize, total == null ? 0 : total);
    }

    public Entry getEntity(long id, YearMonth month) {
        requireSchema();
        requirePositiveId(id);
        EntityRow row = entity(id, false).filter(item -> item.status() == Status.APPROVED)
            .orElseThrow(PostFailure::missing);
        LocalDate current = monthOf(clock.instant());
        LocalDate requested = month == null ? current : month.atDay(1);
        if (requested.isAfter(current) || requested.getYear() < 1000) throw PostFailure.invalid("月份超出范围");
        return entryMap(List.of(row), requested).get(id);
    }

    public PageView<AdminEntry> listForReview(Status status, Type type, int page, int pageSize) {
        requireSchema();
        requireAdmin();
        int offset = pageOffset(page, pageSize);
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (status != null) {
            where.append(" AND status=?");
            args.add(status.name());
        }
        if (type != null) {
            where.append(" AND type=?");
            args.add(type.name());
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM campus_entities" + where, Long.class, args.toArray());
        args.add(pageSize);
        args.add(offset);
        List<EntityRow> rows = jdbc.query("SELECT * FROM campus_entities" + where
                + " ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?", (rs, row) -> entityRow(rs), args.toArray());
        Map<Long, Entry> entries = entryMap(rows);
        List<AdminEntry> result = rows.stream().map(row -> new AdminEntry(entries.get(row.id()),
            row.submittedBy(), row.createdAt(), row.updatedAt(), row.reviewedBy(), row.reviewedAt(), row.reviewReason()))
            .toList();
        return new PageView<>(result, page, pageSize, total == null ? 0 : total);
    }

    @Transactional
    public EntityState review(long id, Review review) {
        requireSchema();
        requirePositiveId(id);
        Actor actor = requireAdmin();
        identity.lockActiveActor(actor);
        EntityRow row = entity(id, true).orElseThrow(PostFailure::missing);
        if (row.status() != Status.PENDING) {
            throw PostFailure.conflict("只有待审核条目可以审核");
        }
        Status status = review.decision() == Decision.APPROVE ? Status.APPROVED : Status.REJECTED;
        Instant now = clock.instant();
        jdbc.update("UPDATE campus_entities SET status=?,reviewed_by=?,review_reason=?,reviewed_at=?,updated_at=? "
                + "WHERE id=? AND status='PENDING'",
            status.name(), actor.id(), review.reason(), Timestamp.from(now), Timestamp.from(now), id);
        return new EntityState(id, status);
    }

    @Transactional
    public LikeResult likeEntity(long id, boolean active) {
        requireSchema();
        requirePositiveId(id);
        Actor actor = requireUser();
        identity.lockActiveActor(actor);
        requireApprovedEntity(id, true);
        Instant now = clock.instant();
        List<Boolean> values = jdbc.query("SELECT active FROM campus_entity_likes WHERE entity_id=? AND user_id=? AND month_start=? FOR UPDATE",
            (rs, row) -> rs.getBoolean(1), id, actor.id(), monthOf(now));
        boolean wasActive = !values.isEmpty() && values.getFirst();
        if (wasActive == active) return new LikeResult(active);
        jdbc.update("INSERT INTO campus_entity_likes(entity_id,user_id,active,updated_at,month_start) VALUES (?,?,?,?,?) "
                + "ON DUPLICATE KEY UPDATE active=VALUES(active),updated_at=VALUES(updated_at)",
            id, actor.id(), active, Timestamp.from(now), monthOf(now));
        events.publishEvent(new edu.szu.moments.posts.UserActivity(actor.id(), now));
        return new LikeResult(active);
    }

    @Transactional
    public EntityRatingResult rateEntity(long id, int score) {
        requireSchema();
        requirePositiveId(id);
        if (score < 1 || score > 5) throw PostFailure.invalid("score 必须为 1–5 的 JSON 整数");
        Actor actor = requireUser();
        identity.lockActiveActor(actor);
        requireApprovedEntity(id, true);
        Instant now = clock.instant();
        jdbc.update("INSERT INTO campus_entity_ratings(entity_id,user_id,score,updated_at,month_start) VALUES (?,?,?,?,?) "
                + "ON DUPLICATE KEY UPDATE score=VALUES(score),updated_at=VALUES(updated_at)",
            id, actor.id(), score, Timestamp.from(now), monthOf(now));
        events.publishEvent(new edu.szu.moments.posts.UserActivity(actor.id(), now));
        return new EntityRatingResult(score, ratingSummary(id, monthOf(now), demo(monthOf(now)).dishes().get(id)));
    }

    @Transactional
    public CampusComment addEntityComment(long id, String content) {
        requireSchema();
        requirePositiveId(id);
        String normalized = normalizeComment(content);
        if (words != null) words.requireClean(normalized);
        Actor actor = requireUser();
        identity.lockActiveActor(actor);
        requireApprovedEntity(id, true);
        Instant now = clock.instant();
        jdbc.update("INSERT INTO campus_entity_comments(entity_id,user_id,content,created_at) VALUES (?,?,?,?)",
            id, actor.id(), normalized, Timestamp.from(now));
        Long commentId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        String nickname = jdbc.query("SELECT nickname FROM users WHERE id=? AND status='ACTIVE'",
            rs -> rs.next() ? rs.getString(1) : null, actor.id());
        if (nickname == null) throw PostFailure.dependency();
        events.publishEvent(new edu.szu.moments.posts.UserActivity(actor.id(), now));
        return new CampusComment(Objects.requireNonNull(commentId), actor.id(), nickname, normalized, now);
    }

    public PageView<CampusComment> listEntityComments(long id, int page, int pageSize) {
        requireSchema();
        requirePositiveId(id);
        requireApprovedEntity(id, false);
        int offset = pageOffset(page, pageSize);
        String visible = " FROM campus_entity_comments c JOIN users u ON u.id=c.user_id "
            + "WHERE c.entity_id=? AND c.deleted_at IS NULL AND u.status='ACTIVE'";
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + visible, Long.class, id);
        List<CampusComment> items = jdbc.query("SELECT c.id,c.user_id,u.nickname,c.content,c.created_at" + visible
                + " ORDER BY c.created_at DESC,c.id DESC LIMIT ? OFFSET ?",
            (rs, row) -> new CampusComment(rs.getLong("id"), rs.getLong("user_id"), rs.getString("nickname"),
                rs.getString("content"), instant(rs, "created_at")), id, pageSize, offset);
        return new PageView<>(items, page, pageSize, total == null ? 0 : total);
    }

    @Transactional
    public DeleteResult deleteEntityComment(long entityId, long commentId) {
        requireSchema();
        requirePositiveId(entityId);
        requirePositiveId(commentId);
        Actor actor = requireUser();
        identity.lockActiveActor(actor);
        requireApprovedEntity(entityId, true);
        Instant now = clock.instant();
        int changed = jdbc.update("UPDATE campus_entity_comments SET deleted_at=? "
                + "WHERE id=? AND entity_id=? AND user_id=? AND deleted_at IS NULL",
            Timestamp.from(now), commentId, entityId, actor.id());
        if (changed == 0) {
            boolean exists = exists("SELECT COUNT(*) FROM campus_entity_comments WHERE id=? AND entity_id=?", commentId, entityId);
            if (!exists) throw PostFailure.missing();
            Integer owned = jdbc.queryForObject("SELECT COUNT(*) FROM campus_entity_comments "
                + "WHERE id=? AND entity_id=? AND user_id=?", Integer.class, commentId, entityId, actor.id());
            if (owned == null || owned == 0) throw PostFailure.forbidden("只能删除本人评论");
        }
        return new DeleteResult(true);
    }

    public PageView<CampusRank> liveRanking(Type type, Direction direction, int page, int pageSize) {
        requireSchema();
        pageOffset(page, pageSize);
        YearMonth currentMonth = YearMonth.from(LocalDate.now(clock.withZone(BEIJING)));
        List<CampusRank> ranks = rank(liveScores(type, currentMonth.atDay(1), demo(currentMonth.atDay(1))), direction);
        LocalDate previousMonth = currentMonth.minusMonths(1).atDay(1);
        Map<Long, Integer> prior = snapshotPositions(previousMonth, direction);
        List<CampusRank> withChange = ranks.stream().map(rank -> {
            Integer old = prior.get(rank.entity().id());
            Integer change = old == null ? null : old - rank.rank();
            return new CampusRank(rank.rank(), rank.entity(), rank.contributionAverage(), rank.ratingAverage(),
                rank.ratingCount(), rank.participantCount(), change);
        }).toList();
        var slice = page(withChange, page, pageSize);
        var details = interactions(slice.items().stream().map(CampusRank::entity).toList(), currentMonth.atDay(1));
        return new PageView<>(slice.items().stream().map(r -> new CampusRank(r.rank(), details.get(r.entity().id()),
            r.contributionAverage(), r.ratingAverage(), r.ratingCount(), r.participantCount(), r.rankChange())).toList(),
            page, pageSize, slice.total());
    }

    @Transactional
    public void captureMonth(YearMonth month) {
        if (!schema.available()) return;
        Objects.requireNonNull(month);
        var captured = clock.instant().atZone(BEIJING);
        LocalDate monthStart = month.atDay(1);
        if (exists("SELECT COUNT(*) FROM campus_ranking_months WHERE month_start=?", monthStart)) return;
        var cutoff = month.plusMonths(1).atDay(1).atStartOfDay(BEIJING);
        if (captured.isBefore(cutoff) || !captured.isBefore(cutoff.plusMinutes(1))) {
            throw PostFailure.invalid("仅在北京时间次月首分钟封存上月榜单");
        }
        try {
            jdbc.update("INSERT INTO campus_ranking_months(month_start,captured_at) VALUES (?,?)",
                java.sql.Date.valueOf(monthStart), Timestamp.from(captured.toInstant()));
        } catch (DuplicateKeyException alreadyCaptured) {
            return;
        }
        for (Type type : Type.values()) {
            List<CampusRank> scores = liveScores(type, monthStart, RankingDemo.OFF);
            for (Direction direction : Direction.values()) {
                for (CampusRank rank : rank(scores, direction)) {
                    jdbc.update("INSERT INTO campus_ranking_items(month_start,direction,entity_id,position,"
                            + "contribution_average,rating_average,rating_count,participant_count) VALUES (?,?,?,?,?,?,?,?)",
                        java.sql.Date.valueOf(monthStart), direction.name(), rank.entity().id(), rank.rank(),
                        rank.contributionAverage(), rank.ratingAverage(), rank.ratingCount(), rank.participantCount());
                }
            }
        }
    }

    public PageView<CampusRank> monthHistory(Type type, YearMonth month, Direction direction, int page, int pageSize) {
        requireSchema();
        Objects.requireNonNull(month);
        pageOffset(page, pageSize);
        LocalDate monthStart = month.atDay(1);
        LocalDate previous = month.minusMonths(1).atDay(1);
        if (!exists("SELECT COUNT(*) FROM campus_ranking_months WHERE month_start=?", monthStart)) {
            throw PostFailure.missing();
        }
        Map<Long, Integer> previousPositions = snapshotPositions(previous, direction);
        List<CampusRank> ranks = jdbc.query("SELECT i.position,i.entity_id,i.contribution_average,i.rating_average,"
                + "i.rating_count,i.participant_count,e.id,e.type,e.name,e.campus,e.cafeteria,e.floor,e.department,"
                + "e.image_url,e.location_description,e.status,e.submitted_by,e.reviewed_by,e.review_reason,"
                + "e.created_at,e.updated_at,e.reviewed_at "
                + "FROM campus_ranking_items i JOIN campus_entities e ON e.id=i.entity_id "
                + "WHERE i.month_start=? AND i.direction=? AND e.type=? AND e.status='APPROVED' "
                + "ORDER BY i.position", (rs, rowNum) -> {
                    EntityRow entity = entityRow(rs);
                    Entry entry = entry(entity, new RatingSummary(rs.getBigDecimal("rating_average"),
                        rs.getLong("rating_count")));
                    Integer old = previousPositions.get(entity.id());
                    int rank = rs.getInt("position");
                    return new CampusRank(rank, entry, rs.getBigDecimal("contribution_average"),
                        rs.getBigDecimal("rating_average"), rs.getLong("rating_count"),
                        rs.getLong("participant_count"), old == null ? null : old - rank);
                }, java.sql.Date.valueOf(monthStart), direction.name(), type.name());
        return page(ranks, page, pageSize);
    }

    /** Called in M01's user-disable transaction. Past weekly snapshots are immutable. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void cleanupDisabledUser(long userId) {
        requirePositiveId(userId);
        if (!schema.available()) return;
        Instant now = clock.instant();
        jdbc.update("UPDATE campus_entity_comments SET deleted_at=? WHERE user_id=? AND deleted_at IS NULL",
            Timestamp.from(now), userId);
        jdbc.update("UPDATE campus_entity_likes SET active=FALSE,updated_at=? WHERE user_id=? AND active=TRUE",
            Timestamp.from(now), userId);
        jdbc.update("DELETE FROM campus_entity_ratings WHERE user_id=?", userId);
    }

    private WeeklyRanking weeklyRanking(LocalDate weekStart, boolean current) {
        Instant start = weekStart.atStartOfDay(BEIJING).toInstant();
        Instant weekEnd = weekStart.plusWeeks(1).atStartOfDay(BEIJING).toInstant();
        List<WeeklyItem> candidates;
        if (current) {
            Instant afterNow = clock.instant().truncatedTo(ChronoUnit.MICROS).plus(1, ChronoUnit.MICROS);
            Instant cutoff = afterNow.isBefore(weekEnd) ? afterNow : weekEnd;
            candidates = topWeeklyScores(start, cutoff).stream()
                .map(row -> new WeeklyItem(0, row.postId(), row.score())).toList();
        } else {
            candidates = jdbc.query("SELECT position,post_id,score FROM weekly_post_ranking_items "
                    + "WHERE week_start=? ORDER BY position",
                (rs, row) -> new WeeklyItem(rs.getInt("position"), rs.getLong("post_id"), rs.getLong("score")),
                java.sql.Date.valueOf(weekStart));
            if (!exists("SELECT COUNT(*) FROM weekly_post_ranking_periods WHERE week_start=?", weekStart)) {
                throw PostFailure.missing();
            }
        }
        Set<Long> postIds = candidates.stream().map(WeeklyItem::postId).collect(java.util.stream.Collectors.toSet());
        Set<Long> publicIds = current ? postIds : currentPublic(postIds);
        List<WeeklyItem> visible = candidates.stream().filter(item -> publicIds.contains(item.postId()))
            .limit(10).toList();
        if (!current) {
            return new WeeklyRanking(weekStart, weekStart.plusWeeks(1), visible);
        }
        List<WeeklyItem> ranked = new ArrayList<>();
        int rank = 1;
        for (WeeklyItem item : visible) ranked.add(new WeeklyItem(rank++, item.postId(), item.score()));
        return new WeeklyRanking(weekStart, weekStart.plusWeeks(1), ranked);
    }

    private List<WeeklyScore> topWeeklyScores(Instant start, Instant until) {
        if (!until.isAfter(start)) return List.of();
        Timestamp first = Timestamp.from(start);
        Timestamp last = Timestamp.from(until);
        List<WeeklyScore> result = new ArrayList<>(10);
        int offset = 0;
        while (result.size() < 10) {
            List<WeeklyScore> batch = jdbc.query("""
                WITH likes AS (
                    SELECT post_id,user_id,active,
                        ROW_NUMBER() OVER (PARTITION BY post_id,user_id ORDER BY occurred_at DESC,id DESC) AS rn
                    FROM post_like_events WHERE occurred_at>=? AND occurred_at<?
                ), ratings_in_week AS (
                    SELECT post_id,user_id,score,
                        ROW_NUMBER() OVER (PARTITION BY post_id,user_id ORDER BY occurred_at DESC,id DESC) AS rn
                    FROM post_rating_events WHERE occurred_at>=? AND occurred_at<?
                ), events AS (
                    SELECT post_id,user_id,1 AS points FROM likes WHERE rn=1 AND active
                    UNION ALL
                    SELECT post_id,user_id,CASE score WHEN 1 THEN -2 WHEN 2 THEN -1 WHEN 3 THEN 0 ELSE 1 END
                    FROM ratings_in_week WHERE rn=1
                    UNION ALL
                    SELECT DISTINCT post_id,user_id,1 FROM comments WHERE created_at>=? AND created_at<?
                        AND ((status='ACTIVE' AND deleted_at IS NULL) OR deleted_at>=?)
                ), people AS (
                    SELECT post_id,user_id,LEAST(2,GREATEST(-2,SUM(points))) AS points
                    FROM events GROUP BY post_id,user_id HAVING LEAST(2,GREATEST(-2,SUM(points)))<>0
                ), totals AS (
                    SELECT post_id,SUM(points) AS score FROM people GROUP BY post_id
                )
                SELECT t.post_id,t.score FROM totals t JOIN posts p ON p.id=t.post_id
                ORDER BY t.score DESC,CAST(p.text AS BINARY),t.post_id LIMIT ? OFFSET ?
                """, (rs, row) -> new WeeklyScore(rs.getLong(1), rs.getLong(2)),
                first, last, first, last, first, last, last, CANDIDATE_BATCH, offset);
            if (batch.isEmpty()) break;
            Set<Long> batchIds = batch.stream().map(WeeklyScore::postId).collect(java.util.stream.Collectors.toSet());
            Set<Long> visible = currentPublic(batchIds);
            batch.stream().filter(item -> visible.contains(item.postId())).limit(10L - result.size())
                .forEachOrdered(result::add);
            if (batch.size() < CANDIDATE_BATCH) break;
            offset += batch.size();
        }
        return result;
    }

    private static LocalDate monthOf(Instant instant) {
        return instant.atZone(BEIJING).toLocalDate().withDayOfMonth(1);
    }

    private RankingDemo demo(LocalDate month) {
        LocalDate today = LocalDate.now(clock.withZone(BEIJING));
        return today.withDayOfMonth(1).equals(month) ? RankingDemo.current(today) : RankingDemo.OFF;
    }

    private List<CampusRank> liveScores(Type type, LocalDate month, RankingDemo demo) {
        int minimum = type == Type.DISH && !demo.dishes().isEmpty() ? 0 : MINIMUM_RATERS;
        List<CampusRank> ranked = new ArrayList<>();
        long afterId = 0;
        while (true) {
            List<EntityRow> batch = jdbc.query("""
                SELECT e.* FROM campus_entities e
                WHERE e.status='APPROVED' AND e.type=? AND e.id>?
                  AND (SELECT COUNT(*) FROM campus_entity_ratings r WHERE r.entity_id=e.id AND r.month_start=?)>=?
                ORDER BY e.id LIMIT ?
                """, (rs, row) -> entityRow(rs), type.name(), afterId, month, minimum, CANDIDATE_BATCH);
            if (batch.isEmpty()) return ranked;
            ranked.addAll(scoreBatch(batch, month, demo));
            afterId = batch.getLast().id();
            if (batch.size() < CANDIDATE_BATCH) return ranked;
        }
    }

    private List<CampusRank> scoreBatch(List<EntityRow> entities, LocalDate month, RankingDemo demo) {
        Set<Long> ids = entities.stream().map(EntityRow::id).collect(java.util.stream.Collectors.toSet());
        Map<Long, Map<Long, Integer>> scores = new HashMap<>();
        Map<Long, Set<Long>> participants = new HashMap<>();
        Map<Long, Set<Long>> likedUsers = new HashMap<>();
        var queries = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc);
        var params = Map.of("ids", ids, "month", month);
        queries.query("""
            SELECT entity_id,user_id,score FROM campus_entity_ratings
            WHERE month_start=:month AND entity_id IN (:ids)
            """, params, rs -> {
                long entity = rs.getLong("entity_id");
                long user = rs.getLong("user_id");
                scores.computeIfAbsent(entity, ignored -> new HashMap<>()).put(user, rs.getInt("score"));
                participants.computeIfAbsent(entity, ignored -> new HashSet<>()).add(user);
            });
        queries.query("""
            SELECT entity_id,user_id FROM campus_entity_likes
            WHERE active AND month_start=:month AND entity_id IN (:ids)
            """, params, rs -> {
                long entity = rs.getLong("entity_id");
                long user = rs.getLong("user_id");
                participants.computeIfAbsent(entity, ignored -> new HashSet<>()).add(user);
                likedUsers.computeIfAbsent(entity, ignored -> new HashSet<>()).add(user);
            });

        if (entities.getFirst().type() == Type.DISH) {
            for (long id : ids) {
                Integer score = demo.dishes().get(id);
                if (score == null) continue;
                // Virtual participants are local to this calculation. Real user IDs are positive.
                for (long i = 1; i <= RankingDemo.VOTES; i++) {
                    scores.computeIfAbsent(id, ignored -> new HashMap<>()).put(-i, score);
                    participants.computeIfAbsent(id, ignored -> new HashSet<>()).add(-i);
                }
            }
        }

        // liveScores 每批仅含同一类型，菜品不查动态，旧关联也不进入分母。
        Map<Long, Set<Long>> associationAuthors = entities.getFirst().type() == Type.DISH
            ? Map.of() : requirePostPort().publicAssociationAuthors(ids,
            month.atStartOfDay(BEIJING).toInstant(), month.plusMonths(1).atStartOfDay(BEIJING).toInstant());
        if (associationAuthors == null || !ids.containsAll(associationAuthors.keySet())) {
            throw PostFailure.dependency();
        }
        List<CampusRank> ranks = new ArrayList<>();
        for (EntityRow entity : entities) {
            Map<Long, Integer> entityRatings = scores.getOrDefault(entity.id(), Map.of());
            if (entityRatings.size() < MINIMUM_RATERS) continue;
            Set<Long> entityParticipants = participants.computeIfAbsent(entity.id(), ignored -> new HashSet<>());
            Set<Long> associatedAuthors = associationAuthors.getOrDefault(entity.id(), Set.of());
            if (associatedAuthors == null) throw PostFailure.dependency();
            entityParticipants.addAll(associatedAuthors);

            Set<Long> entityLikes = likedUsers.getOrDefault(entity.id(), Set.of());
            long contribution = 0;
            for (long userId : entityParticipants) {
                int score = entityRatings.getOrDefault(userId, 3);
                int personal = (score - 3) * 40;
                if (entityLikes.contains(userId)) personal += 15;
                if (associatedAuthors.contains(userId)) personal += 5;
                contribution += Math.min(100, personal);
            }
            BigDecimal contributionAverage = BigDecimal.valueOf(contribution, 2)
                .divide(BigDecimal.valueOf(entityParticipants.size()), 4, RoundingMode.HALF_UP);
            BigDecimal average = BigDecimal.valueOf(entityRatings.values().stream().mapToInt(Integer::intValue).sum())
                .divide(BigDecimal.valueOf(entityRatings.size()), 1, RoundingMode.HALF_UP);
            ranks.add(new CampusRank(0, entry(entity, new RatingSummary(average, entityRatings.size())),
                contributionAverage, average, entityRatings.size(), entityParticipants.size(), null));
        }
        return ranks;
    }

    private static List<CampusRank> rank(List<CampusRank> scores, Direction direction) {
        List<CampusRank> ranks = new ArrayList<>(scores);
        Comparator<CampusRank> order = Comparator.comparing(CampusRank::contributionAverage);
        if (direction == Direction.RED) order = order.reversed();
        ranks.sort(order.thenComparing(item -> item.entity().name().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                java.util.Arrays::compareUnsigned)
            .thenComparingLong(item -> item.entity().id()));
        List<CampusRank> ranked = new ArrayList<>(ranks.size());
        for (int index = 0; index < ranks.size(); index++) {
            CampusRank rank = ranks.get(index);
            ranked.add(new CampusRank(index + 1, rank.entity(), rank.contributionAverage(), rank.ratingAverage(),
                rank.ratingCount(), rank.participantCount(), null));
        }
        return List.copyOf(ranked);
    }

    private Set<Long> currentPublic(Set<Long> postIds) {
        if (postIds.isEmpty()) return Set.of();
        Set<Long> visible = requirePostPort().currentlyPublic(postIds);
        if (visible == null || !postIds.containsAll(visible)) throw PostFailure.dependency();
        return visible;
    }

    private CampusRankingPostPort requirePostPort() {
        if (postPort == null) throw PostFailure.dependency();
        return postPort;
    }

    private Long viewerId() {
        try {
            Actor actor = identity.requireActor();
            return actor != null && actor.role() == Role.USER ? actor.id() : null;
        } catch (PostFailure ex) {
            if (ex.status() != 401) throw ex;
            return null;
        }
    }

    private List<Entry> entries(List<EntityRow> rows) {
        Map<Long, Entry> result = entryMap(rows);
        return rows.stream().map(row -> result.get(row.id())).toList();
    }

    private Map<Long, Entry> entryMap(List<EntityRow> rows) {
        return entryMap(rows, monthOf(clock.instant()));
    }

    private Map<Long, Entry> entryMap(List<EntityRow> rows, LocalDate month) {
        if (rows.isEmpty()) return Map.of();
        Set<Long> ids = rows.stream().map(EntityRow::id).collect(java.util.stream.Collectors.toSet());
        Map<Long, RatingSummary> monthly = new HashMap<>();
        Map<Long, RatingSummary> historical = new HashMap<>();
        var queries = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc);
        queries.query("""
            SELECT entity_id, COUNT(*) total, AVG(score) average_score,
                   COUNT(IF(month_start=:month,1,NULL)) monthly_count,
                   AVG(IF(month_start=:month,score,NULL)) monthly_average
            FROM campus_entity_ratings WHERE entity_id IN (:ids) GROUP BY entity_id
            """, Map.of("month", month, "ids", ids), rs -> {
                long id = rs.getLong("entity_id");
                historical.put(id, new RatingSummary(rs.getBigDecimal("average_score").setScale(1, RoundingMode.HALF_UP),
                    rs.getLong("total")));
                if (rs.getLong("monthly_count") > 0) {
                    monthly.put(id, new RatingSummary(rs.getBigDecimal("monthly_average").setScale(1, RoundingMode.HALF_UP),
                        rs.getLong("monthly_count")));
                }
            });
        var additions = demo(month).dishes();
        Map<Long, Entry> result = new HashMap<>();
        for (EntityRow row : rows) {
            if (row.type() == Type.DISH && additions.containsKey(row.id())) {
                monthly.put(row.id(), ratingSummary(row.id(), month, additions.get(row.id())));
            }
            result.put(row.id(), entry(row, monthly.getOrDefault(row.id(), RatingSummary.empty()),
                historical.getOrDefault(row.id(), RatingSummary.empty())));
        }
        return interactions(result.values().stream().toList(), month);
    }

    // Fetch interaction state only for the returned page, even when the full ranking is large.
    private Map<Long, Entry> interactions(List<Entry> entries, LocalDate month) {
        if (entries.isEmpty()) return Map.of();
        var viewer = viewerId();
        var params = Map.of("ids", entries.stream().map(Entry::id).toList(),
            "month", month, "viewer", viewer == null ? 0L : viewer);
        var queries = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc);
        var byId = new HashMap<Long, Entry>();
        entries.forEach(e -> byId.put(e.id(), e));
        queries.query("""
            SELECT e.id, r.score,
              (SELECT COUNT(*) FROM campus_entity_likes l
               WHERE l.entity_id=e.id AND l.month_start=:month AND l.active) likes_total,
              EXISTS(SELECT 1 FROM campus_entity_likes l
               WHERE l.entity_id=e.id AND l.month_start=:month AND l.user_id=:viewer AND l.active) liked,
              (SELECT COUNT(*) FROM campus_entity_comments c JOIN users u ON u.id=c.user_id
               WHERE c.entity_id=e.id AND c.deleted_at IS NULL AND u.status='ACTIVE') comments_total
            FROM campus_entities e LEFT JOIN campus_entity_ratings r
              ON r.entity_id=e.id AND r.month_start=:month AND r.user_id=:viewer
            WHERE e.id IN (:ids)
            """, params, rs -> {
                Entry e = byId.get(rs.getLong("id"));
                byId.put(e.id(), new Entry(e.id(), e.type(), e.name(), e.campus(), e.cafeteria(), e.floor(),
                    e.department(), e.imageUrl(), e.locationDescription(), e.status(), e.rating(), e.historicalRating(),
                    rs.getLong("likes_total"), rs.getLong("comments_total"), rs.getBoolean("liked"),
                    rs.getObject("score", Integer.class)));
            });
        return byId;
    }

    private RatingSummary ratingSummary(long id, LocalDate month, Integer sample) {
        List<RatingSummary> values = jdbc.query("SELECT SUM(score) AS points,COUNT(*) AS count "
                + "FROM campus_entity_ratings WHERE entity_id=? AND month_start=?", (rs, row) -> {
                    long count = rs.getLong("count");
                    long points = rs.getLong("points");
                    if (sample != null) {
                        points += sample * RankingDemo.VOTES;
                        count += RankingDemo.VOTES;
                    }
                    return count == 0 ? RatingSummary.empty() : new RatingSummary(BigDecimal.valueOf(points)
                        .divide(BigDecimal.valueOf(count), 1, RoundingMode.HALF_UP), count);
                }, id, month);
        return values.getFirst();
    }

    private static Entry entry(EntityRow row, RatingSummary rating) {
        return entry(row, rating, null);
    }

    private static Entry entry(EntityRow row, RatingSummary rating, RatingSummary historical) {
        return new Entry(row.id(), row.type(), row.name(), row.campus(), row.cafeteria(), row.floor(),
            row.department(), row.imageUrl(), row.locationDescription(), row.status(), rating, historical, 0, 0, false, null);
    }

    private java.util.Optional<EntityRow> entity(long id, boolean lock) {
        String sql = "SELECT * FROM campus_entities WHERE id=?" + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, (rs, row) -> entityRow(rs), id).stream().findFirst();
    }

    private void requireApprovedEntity(long id, boolean lock) {
        entity(id, lock).filter(item -> item.status() == Status.APPROVED)
            .orElseThrow(PostFailure::missing);
    }

    private void updateEntryImage(Submission submission, long actorId, EntityRow previous) {
        String oldUrl = previous == null ? null : previous.imageUrl();
        if (oldUrl == null && submission.imageUrl() == null) return;
        if (dishImages == null) throw PostFailure.dependency();
        if (oldUrl != null && !oldUrl.equals(submission.imageUrl())) {
            dishImages.release(actorId, previous.id(), oldUrl, clock.instant());
        }
        if (submission.imageUrl() == null) return;
        String path = submission.imageUrl();
        String idText = path.substring("/api/v1/media/".length(), path.length() - "/content".length());
        long mediaId;
        try {
            mediaId = Long.parseLong(idText);
        } catch (NumberFormatException failure) {
            throw PostFailure.invalid("imageUrl 媒体 ID 无效");
        }
        List<MediaCandidate> candidates = media.lockAndInspect(List.of(mediaId));
        if (candidates == null) throw PostFailure.dependency();
        MediaCandidate candidate = candidates.stream().filter(item -> item.id() == mediaId).findFirst()
            .orElseThrow(PostFailure::missing);
        if (candidate.uploadedBy() != actorId) throw PostFailure.forbidden("只能使用本人上传的条目图片");
        if (candidate.type() != MediaType.IMAGE) throw PostFailure.invalid("条目图片必须是图片媒体");
        if (candidate.postId() != null) throw PostFailure.conflict("请上传独立的条目图片");
        if (path.equals(oldUrl) && candidate.status() == MediaStatus.ACTIVE) return;
        if (candidate.status() != MediaStatus.PENDING) throw PostFailure.conflict("图片已被使用");
        dishImages.claim(actorId, mediaId, clock.instant());
    }

    private Map<Long, Integer> snapshotPositions(LocalDate month, Direction direction) {
        Map<Long, Integer> result = new HashMap<>();
        jdbc.query("SELECT entity_id,position FROM campus_ranking_items WHERE month_start=? AND direction=?",
            (org.springframework.jdbc.core.RowCallbackHandler) rs ->
                result.put(rs.getLong("entity_id"), rs.getInt("position")),
            java.sql.Date.valueOf(month), direction.name());
        return result;
    }

    private static <T> PageView<T> page(List<T> items, int page, int pageSize) {
        int offset = pageOffset(page, pageSize);
        if (offset >= items.size()) return new PageView<>(List.of(), page, pageSize, items.size());
        int end = offset + Math.min(items.size() - offset, pageSize);
        return new PageView<>(items.subList(offset, end), page, pageSize, items.size());
    }

    private static int pageOffset(int page, int pageSize) {
        InteractionPage.of(page, pageSize);
        return (page - 1) * pageSize;
    }

    private void requireSchema() {
        if (!schema.available()) throw PostFailure.dependency();
    }

    private Actor requireUser() {
        Actor actor = identity.requireActor();
        if (actor == null || actor.id() < 1 || actor.role() == null) throw PostFailure.unauthenticated();
        if (actor.role() != Role.USER) throw PostFailure.forbidden("管理员不能执行普通用户互动");
        return actor;
    }

    private Actor requireAdmin() {
        Actor actor = identity.requireActor();
        if (actor == null || actor.id() < 1 || actor.role() == null) throw PostFailure.unauthenticated();
        if (actor.role() != Role.ADMIN) throw PostFailure.forbidden("仅管理员可以审核条目");
        return actor;
    }

    private LocalDate currentWeekStart() {
        LocalDate today = LocalDate.now(clock.withZone(BEIJING));
        return today.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
    }

    private static void requireMonday(LocalDate date) {
        if (date == null || date.getDayOfWeek() != java.time.DayOfWeek.MONDAY) {
            throw PostFailure.invalid("weekStart 必须是周一");
        }
    }

    private static void requirePositiveId(long id) {
        if (id < 1) throw PostFailure.invalid("ID 必须为正整数");
    }

    private boolean exists(String sql, Object... args) {
        Integer count = jdbc.queryForObject(sql, Integer.class, args);
        return count != null && count > 0;
    }

    private static String normalizeComment(String value) {
        if (value == null) throw PostFailure.invalid("content 必须为字符串");
        String normalized = value.strip();
        int length = normalized.codePointCount(0, normalized.length());
        if (length < 1 || length > 500) throw PostFailure.invalid("评论长度须为 1–500 字符");
        return normalized;
    }

    private static String placeholders(int count) {
        return String.join(",", java.util.Collections.nCopies(count, "?"));
    }

    private static EntityRow entityRow(ResultSet rs, int rowNum) throws SQLException {
        return entityRow(rs);
    }

    private static EntityRow entityRow(ResultSet rs) throws SQLException {
        long reviewer = rs.getLong("reviewed_by");
        Long reviewedBy = rs.wasNull() ? null : reviewer;
        Timestamp reviewedAtValue = rs.getTimestamp("reviewed_at");
        return new EntityRow(rs.getLong("id"), Type.valueOf(rs.getString("type")), rs.getString("name"),
            rs.getString("campus"), rs.getString("cafeteria"), rs.getString("floor"), rs.getString("department"),
            rs.getString("image_url"), rs.getString("location_description"), Status.valueOf(rs.getString("status")),
            rs.getLong("submitted_by"), reviewedBy, rs.getString("review_reason"), instant(rs, "created_at"),
            instant(rs, "updated_at"), reviewedAtValue == null ? null : reviewedAtValue.toInstant());
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private record EntityRow(long id, Type type, String name, String campus, String cafeteria, String floor,
                             String department, String imageUrl, String locationDescription, Status status,
                             long submittedBy, Long reviewedBy, String reviewReason, Instant createdAt,
                             Instant updatedAt, Instant reviewedAt) {}
    private record WeeklyScore(long postId, long score) {}
}
