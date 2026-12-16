package edu.szu.moments.interaction;

import static edu.szu.moments.interaction.InteractionModels.*;
import edu.szu.moments.interaction.CampusModels.DeleteResult;
import static edu.szu.moments.posts.PostModels.*;

import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import edu.szu.moments.posts.AuthorRecord;
import edu.szu.moments.posts.AuthorRepository;
import edu.szu.moments.posts.IdentityPort;
import edu.szu.moments.posts.PostAccess;
import edu.szu.moments.posts.PostFailure;
import edu.szu.moments.posts.PostModels.Actor;
import edu.szu.moments.posts.PostModels.PostState;
import edu.szu.moments.posts.PostModels.Role;
import edu.szu.moments.posts.RatingPort;

@Service
@Transactional(readOnly = true)
public class InteractionService implements RatingPort {
    private final RatingRepository ratings;
    private final CommentRepository comments;
    private final AuthorRepository authors;
    private final PostAccess posts;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private edu.szu.moments.posts.SensitiveWordPort words;
    private final IdentityPort identity;
    private final Clock clock;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final JdbcTemplate jdbc;
    private final CampusRankingSchema rankingSchema;

    public InteractionService(RatingRepository ratings, CommentRepository comments,
                              AuthorRepository authors, PostAccess posts,
                              IdentityPort identity, @Qualifier("interactionClock") Clock clock,
                              org.springframework.context.ApplicationEventPublisher events,
                              JdbcTemplate jdbc, CampusRankingSchema rankingSchema) {
        this.events = events;
        this.jdbc = jdbc;
        this.rankingSchema = rankingSchema;
        this.ratings = ratings;
        this.comments = comments;
        this.authors = authors;
        this.posts = posts;
        this.identity = identity;
        this.clock = clock;
    }

    @Transactional
    public RatingResult rate(long postId, int score) {
        InteractionPage.requirePostId(postId);
        if (score < 1 || score > 5) {
            throw PostFailure.invalid("score 必须为 1–5 的 JSON 整数");
        }
        Actor actor = requireUser();
        identity.lockActiveActor(actor);
        PostState post = posts.lockVisibleForInteraction(postId);
        rejectAuthor(actor, post);

        Instant now = clock.instant();
        ratings.upsert(postId, actor.id(), score, now);
        if (rankingSchema.available()) recordRatingEvent(postId, actor.id(), score, now);
        events.publishEvent(new edu.szu.moments.posts.UserActivity(actor.id()));
        return new RatingResult(score, summarize(Set.of(postId)).get(postId));
    }

    @Transactional
    public CommentView addComment(long postId, String content) {
        InteractionPage.requirePostId(postId);
        String normalized = normalizeComment(content);
        if (words != null) words.requireClean(normalized);
        Actor actor = requireUser();
        identity.lockActiveActor(actor);
        PostState post = posts.lockVisibleForInteraction(postId);
        rejectAuthor(actor, post);

        CommentEntity saved = comments.saveAndFlush(
            new CommentEntity(postId, actor.id(), normalized, clock.instant()));
        Author author = author(actor.id());
        if (author == null) {
            throw PostFailure.dependency();
        }
        events.publishEvent(new edu.szu.moments.posts.UserActivity(actor.id()));
        return new CommentView(saved.getId(), author, saved.getContent(), saved.getCreatedAt());
    }

    public PageView<CommentView> listComments(long postId, int page, int pageSize) {
        InteractionPage.requirePostId(postId);
        var pageable = InteractionPage.of(page, pageSize);
        posts.requireVisible(postId);
        Page<CommentEntity> result = comments.findByPostIdAndStatus(
            postId, CommentEntity.Status.ACTIVE, pageable);
        Map<Long, Author> authorMap = authorMap(result.getContent().stream()
            .map(CommentEntity::getUserId).collect(Collectors.toSet()));
        var items = result.getContent().stream().map(comment -> {
            Author author = authorMap.get(comment.getUserId());
            if (author == null) {
                throw PostFailure.dependency();
            }
            return new CommentView(comment.getId(), author, comment.getContent(), comment.getCreatedAt());
        }).toList();
        return new PageView<>(items, page, pageSize, result.getTotalElements());
    }

    @Transactional
    public DeleteResult deleteComment(long postId, long commentId) {
        InteractionPage.requirePostId(postId);
        if (commentId < 1) throw PostFailure.invalid("评论 ID 必须为正整数");
        Actor actor = requireUser();
        identity.lockActiveActor(actor);
        posts.lockVisibleForInteraction(postId);
        List<CommentOwner> matches = jdbc.query("SELECT user_id,status FROM comments WHERE id=? AND post_id=?",
            (rs, row) -> new CommentOwner(rs.getLong("user_id"), rs.getString("status")), commentId, postId);
        if (matches.isEmpty()) throw PostFailure.missing();
        CommentOwner comment = matches.getFirst();
        if (comment.userId() != actor.id()) throw PostFailure.forbidden("只能删除本人评论");
        if (comment.status().equals(CommentEntity.Status.ACTIVE.name())) {
            if (rankingSchema.available()) {
                jdbc.update("UPDATE comments SET status='DELETED',deleted_at=? WHERE id=? AND post_id=? "
                        + "AND user_id=? AND status='ACTIVE'",
                    java.sql.Timestamp.from(clock.instant()), commentId, postId, actor.id());
            } else {
                jdbc.update("UPDATE comments SET status='DELETED' WHERE id=? AND post_id=? "
                        + "AND user_id=? AND status='ACTIVE'", commentId, postId, actor.id());
            }
        }
        return new DeleteResult(true);
    }

    @Override
    public Map<Long, InteractionSummary> interactions(Set<Long> ids) {
        if (ids.isEmpty() || !rankingSchema.available()) return Map.of();
        long viewer = 0;
        try {
            Actor actor = identity.requireActor();
            if (actor != null) viewer = actor.id();
        } catch (PostFailure failure) {
            if (failure.status() != 401) throw failure;
        }
        Map<Long, InteractionSummary> result = new HashMap<>();
        var query = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc);
        query.query("""
            SELECT p.id,
                (SELECT COUNT(*) FROM post_likes WHERE post_id=p.id AND active) AS likes,
                (SELECT COUNT(*) FROM comments WHERE post_id=p.id AND status='ACTIVE') AS comments_total,
                EXISTS(SELECT 1 FROM post_likes WHERE post_id=p.id AND user_id=:viewer AND active) AS liked,
                (SELECT score FROM ratings WHERE post_id=p.id AND user_id=:viewer) AS mine
            FROM posts p WHERE p.id IN (:ids)
            """, Map.of("ids", ids, "viewer", viewer), rs -> {
                result.put(rs.getLong("id"), new InteractionSummary(rs.getLong("likes"), rs.getLong("comments_total"),
                    rs.getBoolean("liked"), rs.getObject("mine", Integer.class)));
            });
        return result;
    }

    @Override
    public Map<Long, RatingSummary> summarize(Set<Long> postIds) {
        if (postIds == null || postIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> ids = postIds.stream().filter(id -> id != null).collect(Collectors.toSet());
        Map<Long, RatingSummary> result = new HashMap<>();
        ids.forEach(id -> result.put(id, RatingSummary.empty()));
        if (ids.isEmpty()) {
            return result;
        }
        for (RatingRepository.RatingAggregate row : ratings.summarize(ids)) {
            BigDecimal average = row.getAverage().setScale(1, RoundingMode.HALF_UP);
            result.put(row.getPostId(), new RatingSummary(average, row.getRatingCount()));
        }
        return result;
    }

    /**
     * Called by M01's UserDisabled listener inside the existing user-disable transaction.
     * MANDATORY prevents partial cleanup in a separate transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int cleanupDisabledUser(long userId) {
        if (userId < 1) {
            throw PostFailure.invalid("用户 ID 必须为正整数");
        }
        Instant now = clock.instant();
        boolean rankingAvailable = rankingSchema.available();
        int deletedComments;
        if (rankingAvailable) {
            deletedComments = comments.softDeleteActiveByUserIdAndTime(userId, now);
        } else {
            deletedComments = comments.softDeleteActiveByUserId(userId);
        }
        ratings.deleteByUserId(userId);
        if (rankingAvailable) {
            jdbc.update("DELETE FROM post_likes WHERE user_id = ?", userId);
            Instant weekStart = java.time.LocalDate.now(clock.withZone(java.time.ZoneId.of("Asia/Shanghai")))
                .with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
                .atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant();
            jdbc.update("DELETE FROM post_like_events WHERE user_id = ? AND occurred_at >= ?", userId,
                java.sql.Timestamp.from(weekStart));
            jdbc.update("DELETE FROM post_rating_events WHERE user_id = ? AND occurred_at >= ?", userId,
                java.sql.Timestamp.from(weekStart));
        }
        return deletedComments;
    }

    private void recordRatingEvent(long postId, long userId, int score, java.time.Instant now) {
        // The event row preserves the latest rating state at a weekly boundary.
        jdbc.update("INSERT INTO post_rating_events(post_id,user_id,score,occurred_at) VALUES (?,?,?,?)",
            postId, userId, score, java.sql.Timestamp.from(now));
    }

    private Actor requireUser() {
        Actor actor = identity.requireActor();
        if (actor == null || actor.id() < 1 || actor.role() == null) {
            throw PostFailure.unauthenticated();
        }
        if (actor.role() != Role.USER) {
            throw PostFailure.forbidden("管理员不能评分或评论");
        }
        return actor;
    }

    private void rejectAuthor(Actor actor, PostState post) {
        if (post.authorId() == actor.id()) {
            throw PostFailure.forbidden("不能对本人动态评分或评论");
        }
    }

    private Author author(long id) {
        return authorMap(Set.of(id)).get(id);
    }

    private Map<Long, Author> authorMap(Set<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return authors.findByIdInAndStatus(ids, "ACTIVE").stream()
            .collect(Collectors.toMap(AuthorRecord::getId,
                author -> new Author(author.getId(), author.getNickname(), author.getAvatarUrl())));
    }

    private static String normalizeComment(String value) {
        if (value == null) {
            throw PostFailure.invalid("content 必须为字符串");
        }
        String normalized = value.strip();
        int length = normalized.codePointCount(0, normalized.length());
        if (length < 1 || length > 500) {
            throw PostFailure.invalid("评论长度须为 1–500 字符");
        }
        return normalized;
    }

    private record CommentOwner(long userId, String status) {}
}
