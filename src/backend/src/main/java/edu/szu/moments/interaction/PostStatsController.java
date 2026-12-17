package edu.szu.moments.interaction;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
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
    private static final String SQL = """
        WITH visible AS (
            SELECT p.id FROM posts p LEFT JOIN appointments a ON a.post_id=p.id
            WHERE p.author_id=:author AND %s
        ), contributions AS (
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
        SELECT SUM(likes),SUM(replies),SUM(score),COUNT(score) FROM contributions
        """.formatted(DatabasePublicPostQuery.VISIBILITY);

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
        var result = db.queryForObject(SQL, Map.of("author", actor.id(), "now", Timestamp.from(clock.instant())),
            (rs, row) -> calculate(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)));
        return ApiResponse.ok(result);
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
