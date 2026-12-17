package edu.szu.moments.posts;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class DatabasePublicPostQuery implements PublicPostQuery {
    public static final String VISIBILITY = """
        p.status = 'ACTIVE' AND EXISTS (SELECT 1 FROM users author
          WHERE author.id=p.author_id AND author.status='ACTIVE')
        AND ((a.id IS NULL AND p.kind NOT IN ('HELP_WANTED','LOST_FOUND'))
             OR (a.id IS NOT NULL AND a.visibility_status <> 'HIDDEN' AND a.publish_at <= :now))
        """;
    private static final String FROM = " FROM posts p LEFT JOIN appointments a ON a.post_id=p.id WHERE ";
    private static final String KIND = "COALESCE(a.kind,p.kind)";
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    private static final String BUSINESS = """
        CASE WHEN a.id IS NULL THEN CAST(p.aid_status AS CHAR)
             WHEN a.business_status IN ('CLOSED','RESOLVED') THEN a.business_status
             WHEN a.kind='LOST_FOUND' THEN 'OPEN'
             WHEN a.deadline<=:now THEN 'DEADLINE_PASSED'
             WHEN a.remaining_count<=0 OR a.approved_count>=a.capacity THEN 'FULL'
             ELSE 'OPEN' END
        """;
    private static final String NEWEST = "p.created_at DESC,p.id DESC";
    private static final int RECOMMEND_LIMIT = 200;
    private static final String HEAT = """
        ((SELECT COUNT(*) FROM ratings r JOIN users ru ON ru.id=r.user_id AND ru.status='ACTIVE'
          WHERE r.post_id=p.id AND r.updated_at >= :weekStart AND r.updated_at < :weekEnd) +
         (SELECT COUNT(*) FROM comments c JOIN users cu ON cu.id=c.user_id AND cu.status='ACTIVE'
          WHERE c.post_id=p.id AND c.status='ACTIVE' AND c.created_at >= :weekStart AND c.created_at < :weekEnd) +
         (SELECT COUNT(*) FROM post_likes l JOIN users lu ON lu.id=l.user_id AND lu.status='ACTIVE'
          WHERE l.post_id=p.id AND l.active AND l.active_since >= :weekStart AND l.active_since < :weekEnd))
        """;
    private static final String FRIEND = """
        EXISTS (SELECT 1 FROM friendships f
          WHERE f.user_low=LEAST(:viewer,p.author_id) AND f.user_high=GREATEST(:viewer,p.author_id))
        """;
    private static final String MATCH = """
        EXISTS (SELECT 1 FROM post_tags pt JOIN tags t ON t.id=pt.tag_id WHERE pt.post_id=p.id AND
          (EXISTS (SELECT 1 FROM user_interests ui JOIN interest_catalog i ON i.id=ui.interest_id
             WHERE ui.user_id=:viewer AND (i.name=t.name OR
               (i.name='摄影摄像' AND t.name IN ('摄影','拍照','摄像')) OR
               (i.name='编程开发' AND t.name IN ('编程','开发','代码')) OR
               (i.name='球类运动' AND t.name IN ('篮球','足球','羽毛球','乒乓球'))))
           OR EXISTS (SELECT 1 FROM posts own JOIN post_tags ot ON ot.post_id=own.id
               LEFT JOIN appointments oa ON oa.post_id=own.id
               WHERE own.author_id=:viewer AND own.created_at>=:weekStart AND own.created_at<:weekEnd
                 AND ot.tag_id=pt.tag_id AND
               %s)))
        """.formatted(VISIBILITY.replace("p.", "own.").replace("a.", "oa."));

    private final NamedParameterJdbcTemplate db;
    private final java.time.Clock clock;

    public DatabasePublicPostQuery(NamedParameterJdbcTemplate db, @Qualifier("postsClock") java.time.Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    @Override
    public PostEntity.Kind visibleKind(long id) {
        return db.query("SELECT " + KIND + FROM + VISIBILITY + " AND p.id=:id",
            new MapSqlParameterSource("id", id).addValue("now", Timestamp.from(clock.instant())),
            (rs, row) -> PostEntity.Kind.valueOf(rs.getString(1))).stream().findFirst().orElse(null);
    }

    @Override
    public Map<Long, AppointmentSummary> appointmentSummaries(List<Long> postIds) {
        if (postIds.isEmpty()) return Map.of();
        return db.query("""
            SELECT a.post_id, a.publish_at, a.deadline, a.capacity, a.remaining_count,
                CASE WHEN a.visibility_status='HIDDEN' THEN 'HIDDEN'
                     WHEN a.publish_at>:now THEN 'SCHEDULED' ELSE 'PUBLIC' END visibility,
            """ + BUSINESS + " business FROM appointments a JOIN posts p ON p.id=a.post_id WHERE a.post_id IN (:postIds)",
            new MapSqlParameterSource("postIds", postIds).addValue("now", Timestamp.from(clock.instant())), rows -> {
            Map<Long, AppointmentSummary> summaries = new HashMap<>();
            while (rows.next()) {
                summaries.put(rows.getLong("post_id"), new AppointmentSummary(
                    rows.getObject("publish_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                    rows.getObject("deadline", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                    rows.getInt("capacity"), rows.getInt("remaining_count"),
                    rows.getString("visibility"), rows.getString("business")));
            }
            return summaries;
        });
    }

    @Override
    public Result find(PostFilter filter, Options options) {
        var now = clock.instant();
        var params = new MapSqlParameterSource("now", Timestamp.from(now));
        var where = new StringBuilder(VISIBILITY);
        if (filter.authorId() != null) { where.append(" AND p.author_id=:author"); params.addValue("author", filter.authorId()); }
        if (filter.from() != null) { where.append(" AND p.created_at>=:from"); params.addValue("from", Timestamp.from(filter.from())); }
        if (filter.until() != null) { where.append(" AND p.created_at<:until"); params.addValue("until", Timestamp.from(filter.until())); }
        if (filter.tag() != null) {
            where.append(" AND EXISTS (SELECT 1 FROM post_tags pt JOIN tags t ON t.id=pt.tag_id WHERE pt.post_id=p.id AND t.name=:tag)");
            params.addValue("tag", filter.tag());
        }
        if (filter.keyword() != null) {
            where.append(" AND p.text LIKE :keyword ESCAPE '!'");
            params.addValue("keyword", "%" + filter.keyword().replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
        }
        if (filter.kind() != null) {
            where.append(" AND ").append(KIND).append("=:kind"); params.addValue("kind", filter.kind().name());
        }
        if (filter.aidStatus() != null) {
            where.append(" AND p.aid_status=:aid"); params.addValue("aid", filter.aidStatus().name());
        }
        if (options.unresolved() && (filter.kind() == null || filter.kind() == PostEntity.Kind.HELP)) {
            where.append(" AND ").append(KIND).append("='HELP' AND p.aid_status='UNRESOLVED'");
        }
        if (filter.status() != null) {
            switch (filter.status()) {
                case RECRUITING -> where.append(" AND (").append(BUSINESS).append(")='OPEN'");
                case FULL -> where.append(" AND (").append(BUSINESS).append(")='FULL'");
                case ENDED -> where.append(" AND (").append(BUSINESS)
                    .append(") IN ('CLOSED','DEADLINE_PASSED','RESOLVED')");
                case SEARCHING -> where.append(" AND (").append(BUSINESS).append(")='OPEN'");
                case FOUND -> where.append(" AND (").append(BUSINESS).append(")='RESOLVED'");
                case CLOSED -> where.append(" AND (").append(BUSINESS).append(")='CLOSED'");
                case UNRESOLVED, RESOLVED -> {
                    // 求助状态已通过 aidStatus 条件应用，这里避免重复过滤。
                }
            }
        }
        if (options.businessStatus() != null) {
            where.append(" AND (").append(BUSINESS).append(")");
            if ("ENDED".equals(options.businessStatus())) {
                where.append(" IN ('CLOSED','DEADLINE_PASSED','RESOLVED')");
            } else {
                where.append("=:business");
                params.addValue("business", options.businessStatus());
            }
        }
        if (options.pendingParticipation()) {
            where.append(" AND a.deadline>:now AND (").append(BUSINESS)
                .append(")='OPEN' AND a.remaining_count>0 AND a.approved_count<a.capacity");
        }
        if (options.viewer() != null) params.addValue("viewer", options.viewer());
        if (options.friendsOnly()) where.append(" AND ").append(FRIEND);

        int offset = (filter.page()-1)*filter.pageSize();
        String select = "SELECT p.id,p.author_id," + KIND + FROM + where + " ORDER BY ";
        boolean recommended = options.order() == Order.RECOMMENDED;
        String order = options.order() == Order.LATEST ? NEWEST : HEAT + " DESC," + NEWEST;
        if (options.order() != Order.LATEST) {
            var monday = now.atZone(BEIJING).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            params.addValue("weekStart", Timestamp.from(monday.atStartOfDay(BEIJING).toInstant()))
                .addValue("weekEnd", Timestamp.from(monday.plusWeeks(1).atStartOfDay(BEIJING).toInstant()));
        }
        if (recommended && options.viewer() != null) {
            order = MATCH + " DESC," + FRIEND + " DESC," + order;
        }
        params.addValue("limit", recommended ? RECOMMEND_LIMIT : filter.pageSize())
            .addValue("offset", recommended ? 0 : offset);
        List<Item> rows = db.query(select + order + " LIMIT :limit OFFSET :offset", params, (rs, row) ->
            new Item(rs.getLong(1), rs.getLong(2), PostEntity.Kind.valueOf(rs.getString(3))));
        if (recommended) {
            var ordered = interleave(rows);
            int start = Math.min(offset, ordered.size());
            return new Result(ordered.subList(start, Math.min(start + filter.pageSize(), ordered.size())), ordered.size());
        }
        long total = db.queryForObject("SELECT COUNT(*)" + FROM + where, params, Long.class);
        return new Result(rows, total);
    }

    static List<Item> interleave(List<Item> rows) {
        var remaining = new ArrayList<>(rows);
        var ordered = new ArrayList<Item>(rows.size());
        while (!remaining.isEmpty()) {
            int index = 0;
            if (!ordered.isEmpty()) {
                long previous = ordered.getLast().authorId();
                while (index < remaining.size() && remaining.get(index).authorId() == previous) index++;
            }
            ordered.add(remaining.remove(index == remaining.size() ? 0 : index));
        }
        return ordered;
    }
}
