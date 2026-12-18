package edu.szu.moments.interaction;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static edu.szu.moments.interaction.PostStatsController.calculate;

class PostStatsTest {
    @Test
    void shanghaiMondayAndMonthBoundary() {
        var now = java.time.Instant.parse("2026-12-06T16:00:00Z");
        var args = new java.util.HashMap<String,Object>();
        PostStatsController.visiblePosts("WEEK", now, args);
        assertThat(args.get("start")).isEqualTo(java.sql.Timestamp.from(now));
        assertThat(args.get("end")).isEqualTo(java.sql.Timestamp.from(now.plusSeconds(604800)));
        PostStatsController.visiblePosts("MONTH", now, args);
        assertThat(args.get("start")).isEqualTo(java.sql.Timestamp.from(java.time.Instant.parse("2026-11-30T16:00:00Z")));
        assertThat(args.get("end")).isEqualTo(java.sql.Timestamp.from(java.time.Instant.parse("2026-12-31T16:00:00Z")));
    }

    @Test
    void countThresholdsAndDowngrades() {
        for (int value : new int[]{9,10,49,50,199,200,199,49,9}) {
            var stats = calculate(value, value, 0, 0);
            assertThat(stats.rating().average()).isNull();
            if (value < 10) assertThat(stats.badges()).isEmpty();
            else {
                int expected = value >= 200 ? 3 : value >= 50 ? 2 : 1;
                assertThat(stats.badges()).hasSize(2).allMatch(b -> b.level() == expected);
            }
        }
    }

    @Test
    void roundedDisplayNeverAwardsNextLevel() {
        assertThat(calculate(0,0,45,9).badges()).isEmpty();
        assertThat(calculate(0,0,40,10).badges().getFirst().name()).isEqualTo("口碑不错");
        int level = 0;
        for (int threshold : new int[]{80,90,96}) {
            var below = calculate(0,0,threshold - 1,20);
            var exact = calculate(0,0,threshold,20);
            assertThat(below.rating().average()).isEqualTo(exact.rating().average());
            assertThat(below.badges().stream().mapToInt(b -> b.level()).sum()).isEqualTo(level);
            assertThat(exact.badges().getFirst().level()).isEqualTo(++level);
            assertThat(calculate(0,0,threshold + 1,20).badges().getFirst().level()).isEqualTo(level);
        }
    }
}
