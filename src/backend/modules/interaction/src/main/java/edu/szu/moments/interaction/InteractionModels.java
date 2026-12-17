package edu.szu.moments.interaction;

import java.time.Instant;
import java.util.List;
import edu.szu.moments.posts.PostFailure;

import edu.szu.moments.posts.PostModels.Author;
import edu.szu.moments.posts.PostModels.RatingSummary;

public final class InteractionModels {
    private InteractionModels() {}

    public record RatingResult(int score, RatingSummary rating) {}

    public record CommentImage(long id, String url, String thumbnailUrl, Integer width, Integer height) {}
    public record CommentInput(String content, List<Long> imageIds, String clientRequestId) {
        public CommentInput {
            if (content == null) throw PostFailure.invalid("评论须为文字");
            content = content.strip();
            if (imageIds == null || imageIds.size() > 3 || imageIds.stream().anyMatch(id -> id == null || id <= 0)
                    || imageIds.stream().distinct().count() != imageIds.size()) {
                throw PostFailure.invalid("请选择最多三张不同的图片");
            }
            imageIds = List.copyOf(imageIds);
            if (content.isEmpty() && imageIds.isEmpty()) throw PostFailure.invalid("请填写评论或选择图片");
            if (content.codePointCount(0, content.length()) > 500) throw PostFailure.invalid("评论最多 500 字");
            if (clientRequestId != null && !clientRequestId.matches("[A-Za-z0-9._-]{1,64}"))
                throw PostFailure.invalid("请求标识无效");
        }
    }
    public record CommentView(long id, Author author, String content, Instant createdAt,
                              List<CommentImage> images) {}
}
