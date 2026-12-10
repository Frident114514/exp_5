package edu.szu.moments.mutualaid;

import java.time.Instant;
import jakarta.persistence.*;

/** 只追加的互助操作记录；没有更新或删除入口。 */
@Entity
@Table(name = "mutual_aid_operation_logs")
public class OperationLogEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "post_id", nullable = false)
    private long postId;

    @Column(name = "actor_id", nullable = false)
    private long actorId;

    @Column(nullable = false, length = 32)
    private String action;

    @Column(name = "from_status", length = 24)
    private String fromStatus;

    @Column(name = "to_status", length = 24)
    private String toStatus;

    @Column(length = 500)
    private String detail;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected OperationLogEntity() {}

    OperationLogEntity(long postId, long actorId, String action, String fromStatus, String toStatus,
                       String detail, Instant now) {
        this.postId = postId;
        this.actorId = actorId;
        this.action = action;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.detail = detail;
        this.createdAt = now;
    }

    public Long getId() { return id; }
    public long getPostId() { return postId; }
    public long getActorId() { return actorId; }
    public String getAction() { return action; }
    public String getFromStatus() { return fromStatus; }
    public String getToStatus() { return toStatus; }
    public String getDetail() { return detail; }
    public Instant getCreatedAt() { return createdAt; }
}
