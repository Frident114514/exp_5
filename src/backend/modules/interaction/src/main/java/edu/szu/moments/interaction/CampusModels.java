package edu.szu.moments.interaction;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import edu.szu.moments.posts.PostModels.RatingSummary;

public final class CampusModels {
    private CampusModels() {}

    public enum Type { DISH, TEACHER }
    public enum Status { PENDING, APPROVED, REJECTED }
    public enum Decision { APPROVE, REJECT }
    public enum Direction { RED, BLACK }

    record Submission(Type type, String name, String campus, String cafeteria, String floor,
                      String department, String imageUrl, String locationDescription) {}
    record Review(Decision decision, String reason) {}

    public record LikeResult(boolean active) {}
    public record DeleteResult(boolean deleted) {}
    public record EntityState(long id, Status status) {}
    public record Entry(long id, Type type, String name, String campus, String cafeteria, String floor,
                        String department, String imageUrl, String locationDescription,
                        Status status, RatingSummary rating, RatingSummary historicalRating,
                        long likeCount, long commentCount, boolean liked, Integer myRating) {
        @com.fasterxml.jackson.annotation.JsonProperty("rankingHint")
        public String rankingHint() {
            return rankingEligible() ? null : "评价人数不足，暂未入榜";
        }

        @com.fasterxml.jackson.annotation.JsonProperty("rankingEligible")
        public boolean rankingEligible() {
            return status == Status.APPROVED && rating.count() >= CampusRankingService.MINIMUM_RATERS;
        }
    }
    public record AdminEntry(Entry entity, long submittedBy, Instant createdAt, Instant updatedAt,
                             Long reviewedBy, Instant reviewedAt, String reviewReason) {}
    public record CampusComment(long id, long userId, String nickname, String content, Instant createdAt) {}
    public record WeeklyItem(int rank, long postId, long score) {}
    public record WeeklyRanking(LocalDate weekStart, LocalDate weekEnd, List<WeeklyItem> items) {}
    public record CampusRank(int rank, Entry entity, BigDecimal contributionAverage, BigDecimal ratingAverage,
                             long ratingCount, long participantCount, Integer rankChange) {}
    public record EntityRatingResult(int score, RatingSummary rating) {}
}
