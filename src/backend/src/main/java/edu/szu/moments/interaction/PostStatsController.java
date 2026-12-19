package edu.szu.moments.interaction;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.HashMap;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MultiValueMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import edu.szu.moments.posts.ApiResponse;
import edu.szu.moments.posts.DatabasePublicPostQuery;
import edu.szu.moments.posts.IdentityPort;
import edu.szu.moments.posts.PostFailure;
import edu.szu.moments.posts.PostModels.RatingSummary;
import edu.szu.moments.posts.PostModels.Role;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PostStatsController {
    // Match the postcard publication rule for both calendar buckets and range filters.
    private static final String PUBLIC_AT =
        "CASE WHEN a.publish_at > p.created_at THEN a.publish_at ELSE p.created_at END";
    private static final String VISIBLE = """
        WITH visible AS (
            SELECT p.id, DATE(CONVERT_TZ(%s,'+00:00','+08:00')) day_key
            FROM posts p LEFT JOIN appointments a ON a.post_id=p.id
            WHERE p.author_id=:author AND %s
        """.formatted(PUBLIC_AT, DatabasePublicPostQuery.VISIBILITY);
    private static final String CONTRIBUTIONS = """
        , contributions AS (
            SELECT 1 likes,0 replies,NULL score FROM visible v JOIN post_likes l ON l.post_id=v.id
              JOIN users u ON u.id=l.user_id WHERE l.active AND u.status='ACTIVE' AND u.id<>:author
            UNION ALL
            SELECT 0,1,NULL FROM visible v JOIN comments c ON c.post_id=v.id
              JOIN users u ON u.id=c.user_id WHERE c.status='ACTIVE' AND c.deleted_at IS NULL
              AND u.status='ACTIVE' AND u.id<>:author
            UNION ALL
            SELECT 0,0,r.score FROM visible v JOIN ratings r ON r.post_id=v.id
              JOIN users u ON u.id=r.user_id WHERE u.status='ACTIVE' AND u.id<>:author
        )
        SELECT SUM(likes),SUM(replies),SUM(score),COUNT(score),ROUND(AVG(score),1) FROM contributions
        """;

    private final NamedParameterJdbcTemplate db;
    private final IdentityPort identity;
    private final Clock clock;

    public PostStatsController(NamedParameterJdbcTemplate db, IdentityPort identity,
                               @Qualifier("postsClock") Clock clock) {
        this.db = db;
        this.identity = identity;
        this.clock = clock;
    }

    record Badge(String code, String name, int level, Number currentValue, Number nextThreshold) {}
    record Stats(long totalLikes, long totalComments, RatingSummary rating, long ratingCount, List<Badge> badges) {}

    @GetMapping("/api/v1/users/me/post-stats")
    public ApiResponse<Stats> mine(@RequestParam Map<String, String> params) {
        var actor = identity.requireActor();
        if (actor.role() != Role.USER) throw PostFailure.forbidden("仅普通用户可查看本人统计");
        if (!params.isEmpty()) throw PostFailure.invalid("只能查看本人的统计");
        var result = db.queryForObject(VISIBLE + ")" + CONTRIBUTIONS, Map.of("author", actor.id(), "now", Timestamp.from(clock.instant())),
            (rs, row) -> calculate(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)));
        return ApiResponse.ok(result);
    }

    record Overview(long postCount, long activeDays, long textCount, BigDecimal textRatio,
                    long imageCount, BigDecimal imageRatio, long videoCount, BigDecimal videoRatio) {}
    record PeriodCount(String date, long postCount) {}
    record Tag(String name, long postCount) {}
    record Interactions(long totalLikes, long totalComments, RatingSummary rating) {}
    record Footprint(Overview overview, List<PeriodCount> trend, List<Tag> topTags, Interactions interactions) {}

    static String visiblePosts(String range, Instant now, Map<String, Object> args) {
        if ("ALL".equals(range)) return VISIBLE + ")";
        var zone = ZoneId.of("Asia/Shanghai");
        var today = now.atZone(zone).toLocalDate();
        var start = switch (range) {
            case "WEEK" -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case "MONTH" -> today.withDayOfMonth(1);
            default -> throw PostFailure.invalid("range 仅支持 WEEK、MONTH 或 ALL");
        };
        var end = "WEEK".equals(range) ? start.plusWeeks(1) : start.plusMonths(1);
        args.put("start", Timestamp.from(start.atStartOfDay(zone).toInstant()));
        args.put("end", Timestamp.from(end.atStartOfDay(zone).toInstant()));
        return VISIBLE + """
            AND %1$s>=:start
            AND %1$s<:end)
            """.formatted(PUBLIC_AT);
    }

    @GetMapping("/api/v1/users/me/creation-footprint")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ApiResponse<Footprint> footprint(@RequestParam MultiValueMap<String,String> params) {
        var actor = identity.requireActor();
        if (actor.role() != Role.USER) throw PostFailure.forbidden("仅普通用户可查看本人足迹");
        if (!params.isEmpty() && (params.size() != 1 || !params.containsKey("range")
                || params.get("range").size() != 1)) {
            throw PostFailure.invalid("仅可指定一次 range");
        }
        var now = clock.instant();
        var args = new HashMap<String, Object>();
        args.put("author", actor.id());
        args.put("now", Timestamp.from(now));
        String range = params.isEmpty() ? "ALL" : params.getFirst("range");
        String posts = visiblePosts(range, now, args);
        var overview = db.queryForObject(posts + """
            , classified AS (
                SELECT v.id,v.day_key,MAX(CASE m.type WHEN 'VIDEO' THEN 2 WHEN 'IMAGE' THEN 1 ELSE 0 END) AS kind
                FROM visible v LEFT JOIN media m ON m.post_id=v.id AND m.status='ACTIVE'
                GROUP BY v.id,v.day_key
            )
            SELECT COUNT(*),COUNT(DISTINCT day_key),
                   COUNT(IF(kind=0,1,NULL)),COALESCE(ROUND(AVG(kind=0),4),0),
                   COUNT(IF(kind=1,1,NULL)),COALESCE(ROUND(AVG(kind=1),4),0),
                   COUNT(IF(kind=2,1,NULL)),COALESCE(ROUND(AVG(kind=2),4),0)
            FROM classified
            """, args, (rs, row) -> new Overview(rs.getLong(1), rs.getLong(2),
                rs.getLong(3), rs.getBigDecimal(4), rs.getLong(5), rs.getBigDecimal(6),
                rs.getLong(7), rs.getBigDecimal(8)));
        boolean monthly = "ALL".equals(range);
        String bucket = monthly ? "DATE_FORMAT(day_key,'%Y-%m')" : "day_key";
        var counts = db.query(posts + " SELECT " + bucket + " AS period_key, COUNT(*) FROM visible"
            + " GROUP BY period_key ORDER BY period_key", args,
            (rs, row) -> new PeriodCount(rs.getString(1), rs.getLong(2)));
        var trend = fillGaps(counts, monthly, now, args);
        var tags = db.query(posts + """
            SELECT t.name,COUNT(*) AS uses_count FROM visible v JOIN post_tags pt ON pt.post_id=v.id
            JOIN tags t ON t.id=pt.tag_id GROUP BY t.id,t.name
            ORDER BY uses_count DESC,CAST(t.name AS BINARY),t.id LIMIT 5
            """, args, (rs, row) -> new Tag(rs.getString(1), rs.getLong(2)));
        var received = db.queryForObject(posts + CONTRIBUTIONS, args,
            (rs, row) -> new Interactions(rs.getLong(1), rs.getLong(2),
                new RatingSummary(rs.getBigDecimal(5), rs.getLong(4))));
        return ApiResponse.ok(new Footprint(overview, trend, tags, received));
    }

    private static List<PeriodCount> fillGaps(List<PeriodCount> counts, boolean monthly,
                                              Instant now, Map<String, Object> args) {
        var zone = ZoneId.of("Asia/Shanghai");
        LocalDate start;
        LocalDate end;
        if (monthly) {
            if (counts.isEmpty()) return List.of();
            start = YearMonth.parse(counts.get(0).date()).atDay(1);
            end = YearMonth.from(now.atZone(zone)).plusMonths(1).atDay(1);
        } else {
            start = ((Timestamp) args.get("start")).toInstant().atZone(zone).toLocalDate();
            end = ((Timestamp) args.get("end")).toInstant().atZone(zone).toLocalDate();
        }
        var totals = new HashMap<String, Long>();
        for (var point : counts) totals.put(point.date(), point.postCount());
        var result = new ArrayList<PeriodCount>();
        for (var date = start; date.isBefore(end); date = monthly ? date.plusMonths(1) : date.plusDays(1)) {
            String key = monthly ? YearMonth.from(date).toString() : date.toString();
            result.add(new PeriodCount(key, totals.getOrDefault(key, 0L)));
        }
        return result;
    }

    static Stats calculate(long likes, long comments, long sum, long count) {
        var badges = new ArrayList<Badge>();
        countBadge(badges, "LIKES", likes, "初露人气", "人气之星", "人气王");
        countBadge(badges, "COMMENTS", comments, "话题萌芽", "讨论焦点", "话题中心");
        BigDecimal average = count == 0 ? null : BigDecimal.valueOf(sum)
            .divide(BigDecimal.valueOf(count), 1, RoundingMode.HALF_UP);
        if (count >= 10) {
            int[] tenths = {40, 45, 48};
            String[] names = {"口碑不错", "备受好评", "口碑之星"};
            for (int i = 2; i >= 0; i--) {
                if (sum * 10 >= count * tenths[i]) {
                    badges.add(new Badge("RATING", names[i], i + 1, average,
                        i == 2 ? null : BigDecimal.valueOf(tenths[i + 1], 1)));
                    break;
                }
            }
        }
        return new Stats(likes, comments, new RatingSummary(average, count), count, List.copyOf(badges));
    }

    private static void countBadge(List<Badge> badges, String code, long value, String... names) {
        long[] thresholds = {10, 50, 200};
        for (int i = thresholds.length - 1; i >= 0; i--) {
            if (value >= thresholds[i]) {
                badges.add(new Badge(code, names[i], i + 1, value, i == 2 ? null : thresholds[i + 1]));
                break;
            }
        }
    }
}
