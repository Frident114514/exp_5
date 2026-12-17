package edu.szu.moments.posts;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

public final class PostModels {
    private PostModels() {}

    public enum Role { USER, ADMIN }
    public enum MediaType { IMAGE, VIDEO }
    public enum MediaStatus { PENDING, ACTIVE, DELETED }

    public record Actor(long id, Role role) {}
    public record Author(long id, String nickname, String avatarUrl) {
        public Author(long id,String nickname){this(id,nickname,null);}
    }
    public record CreatedPost(long id) {}
    public record MediaCandidate(long id, long uploadedBy, Long postId,
                                 MediaType type, MediaStatus status) {}
    public record MediaView(long id, MediaType type, String url, String previewUrl) {
        public MediaView(long id, MediaType type, String url) {
            this(id, type, url, null);
        }
    }
    public record RatingSummary(BigDecimal average, long count) {
        public static RatingSummary empty() {
            return new RatingSummary(null, 0);
        }
    }
    public record InteractionSummary(long likeCount, long commentCount, boolean liked, Integer myRating) {
        public static final InteractionSummary EMPTY = new InteractionSummary(0, 0, false, null);
    }
    public record PostView(long id, Author author, String text, List<MediaView> media,
                           List<String> tags, Instant createdAt, Instant updatedAt,
                           RatingSummary rating, @JsonUnwrapped InteractionSummary interaction,
                           PostEntity.Kind kind, PostEntity.AidStatus aidStatus,
                           String visibilityStatus, String businessStatus, String statusText) {
        /** 兼容 M02 既有调用方：未提供中文状态时 statusText 为 null。 */
        public PostView(long id, Author author, String text, List<MediaView> media,
                        List<String> tags, Instant createdAt, Instant updatedAt,
                        RatingSummary rating, InteractionSummary interaction,
                        PostEntity.Kind kind, PostEntity.AidStatus aidStatus,
                        String visibilityStatus, String businessStatus) {
            this(id, author, text, media, tags, createdAt, updatedAt, rating, interaction,
                kind, aidStatus, visibilityStatus, businessStatus, null);
        }
    }
    public record AdminPostView(@JsonUnwrapped PostView post, Instant publishAt,
                                Instant deadline, Integer capacity, Integer remainingCount) {}
    public record PageView<T>(List<T> items, int page, int pageSize, long total) {}
    public record PostState(long id, long authorId) {}
    /** 供 M07 互助模块读取分类与求助状态；不改变 PostState 的既有调用方。 */
    public record PostSnapshot(long id, long authorId, PostEntity.Kind kind, PostEntity.AidStatus aidStatus) {}
    public record TagAssignment(long postId, String name) {}
}
