package edu.szu.moments.notifications;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.api.PageData;
import edu.szu.moments.posts.DatabasePublicPostQuery;
import edu.szu.moments.posts.IdentityPort;
import edu.szu.moments.posts.NotificationPort;
import edu.szu.moments.posts.PostModels.Actor;
import edu.szu.moments.posts.PostModels.Role;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationService implements NotificationPort {
    private final JdbcTemplate jdbc;
    private final IdentityPort identity;
    private final NamedParameterJdbcTemplate query;

    public NotificationService(JdbcTemplate jdbc, IdentityPort identity) {
        this.jdbc = jdbc;
        this.identity = identity;
        this.query = new NamedParameterJdbcTemplate(jdbc);
    }

    @Transactional(readOnly = true)
    public PageData<NotificationView> list(int page, int pageSize) {
        Actor actor = requireUser();
        int safePage = requirePage(page, pageSize);
        long offset = (long) (safePage - 1) * pageSize;
        List<NotificationView> items = query.query("""
                SELECT n.id, n.notification_type, n.post_id, a.id AS appointment_id,
                       CASE WHEN %s THEN SUBSTRING(p.text, 1, 120) END AS post_text,
                       n.actor_id, CASE WHEN u.status = 'ACTIVE' THEN u.nickname ELSE '已停用用户' END AS nickname,
                       n.registration_id, n.registration_status, n.created_at, n.read_at
                  FROM user_notifications n
                  JOIN posts p ON p.id = n.post_id
                  LEFT JOIN appointments a ON a.post_id = n.post_id
                  JOIN users u ON u.id = n.actor_id
                 WHERE n.recipient_id = :recipient
                 ORDER BY n.id DESC
                 LIMIT :size OFFSET :offset
                """.formatted(DatabasePublicPostQuery.VISIBILITY),
                java.util.Map.of("recipient", actor.id(), "size", pageSize, "offset", offset,
                    "now", Timestamp.from(Instant.now())), (rs, row) -> new NotificationView(
                    rs.getLong("id"), rs.getString("notification_type"), rs.getLong("post_id"),
                    rs.getString("post_text"), rs.getLong("actor_id"), rs.getString("nickname"),
                    rs.getObject("appointment_id", Long.class), rs.getObject("registration_id", Long.class),
                    rs.getString("registration_status"),
                    rs.getTimestamp("created_at").toInstant(),
                    rs.getTimestamp("read_at") == null ? null : rs.getTimestamp("read_at").toInstant()));
        Long total = jdbc.queryForObject(
            "SELECT COUNT(*) FROM user_notifications WHERE recipient_id = ?", Long.class, actor.id());
        return new PageData<>(items, safePage, pageSize, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public long unreadCount() {
        Actor actor = requireUser();
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM user_notifications WHERE recipient_id = ? AND read_at IS NULL",
            Long.class, actor.id());
        return count == null ? 0 : count;
    }

    @Transactional
    public int markAllRead() {
        Actor actor = requireUser();
        Instant now = Instant.now();
        return jdbc.update("UPDATE user_notifications SET read_at = ? WHERE recipient_id = ? AND read_at IS NULL",
            Timestamp.from(now), actor.id());
    }

    @Transactional
    public int markRead(long id) {
        Actor actor = requireUser();
        return jdbc.update("UPDATE user_notifications SET read_at = ? WHERE recipient_id = ? AND id = ? AND read_at IS NULL",
            Timestamp.from(Instant.now()), actor.id(), id);
    }

    @Override
    @Transactional
    public void recordPostInteraction(long recipientId, long actorId, long postId, String type) {
        requireInteractionType(type);
        // 互动服务已锁定可见动态，接收人取自该行的 authorId。
        insert(recipientId, actorId, postId, type, null, null);
    }

    @Override
    @Transactional
    public void recordRegistration(long recipientId, long actorId, long postId,
                                   long registrationId, String status) {
        String type = switch (status) {
            case "PENDING" -> "REGISTRATION_SUBMITTED";
            case "CANCELLED" -> "REGISTRATION_CANCELLED";
            case "APPROVED" -> "REGISTRATION_APPROVED";
            case "REJECTED" -> "REGISTRATION_REJECTED";
            case "CLOSED" -> "REGISTRATION_CLOSED";
            default -> throw new IllegalArgumentException("Unsupported registration notification status");
        };
        insert(recipientId, actorId, postId, type, registrationId, status);
    }

    private void insert(long recipientId, long actorId, long postId, String type,
                        Long registrationId, String registrationStatus) {
        if (recipientId < 1 || actorId < 1 || postId < 1 || recipientId == actorId) return;
        jdbc.update("""
            INSERT INTO user_notifications
                (recipient_id, actor_id, post_id, notification_type, registration_id, registration_status, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """, recipientId, actorId, postId, type, registrationId, registrationStatus,
            Timestamp.from(Instant.now()));
    }

    private Actor requireUser() {
        Actor actor = identity.requireActor();
        if (actor.role() != Role.USER) throw new ApiFailure(HttpStatus.FORBIDDEN, "FORBIDDEN", "管理员不能查看用户消息");
        return actor;
    }

    private static int requirePage(int page, int pageSize) {
        if (page < 1 || pageSize < 1 || pageSize > 50)
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "页码从 1 开始，每页 1–50 条");
        return page;
    }

    private static void requireInteractionType(String type) {
        if (!List.of("POST_LIKE", "POST_COMMENT", "POST_RATING").contains(type))
            throw new IllegalArgumentException("Unsupported interaction notification type");
    }

    public record NotificationView(long id, String type, long postId, String postText,
                                   long actorId, String actorNickname, Long appointmentId, Long registrationId,
                                   String registrationStatus, Instant createdAt, Instant readAt) {}
}
