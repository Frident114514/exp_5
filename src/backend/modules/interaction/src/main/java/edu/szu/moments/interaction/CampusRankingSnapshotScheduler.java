package edu.szu.moments.interaction;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Retries weekly capture daily and captures the closed month at the first minute of a new month. */
@Component
public class CampusRankingSnapshotScheduler {
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    private final CampusRankingService rankings;
    private final Clock clock;

    public CampusRankingSnapshotScheduler(CampusRankingService rankings,
                                          @org.springframework.beans.factory.annotation.Qualifier("interactionClock")
                                          Clock clock) {
        this.rankings = rankings;
        this.clock = clock;
    }

    @Scheduled(cron = "0 15 0 * * *", zone = "Asia/Shanghai")
    public void captureClosedWeek() {
        LocalDate today = LocalDate.now(clock.withZone(BEIJING));
        LocalDate currentWeek = today.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        rankings.captureWeek(currentWeek.minusWeeks(1));
    }

    @Scheduled(cron = "0 0 0 1 * *", zone = "Asia/Shanghai")
    public void captureClosedMonth() {
        YearMonth currentMonth = YearMonth.from(LocalDate.now(clock.withZone(BEIJING)));
        rankings.captureMonth(currentMonth.minusMonths(1));
    }
}
