package edu.szu.moments.mutualaid;

import java.time.Instant;
import jakarta.persistence.*;
import edu.szu.moments.mutualaid.MutualAidModels.HelpStatus;

@Entity
@Table(name = "help_requests")
public class HelpRequestEntity {
    @Id
    @Column(name = "post_id", nullable = false)
    private Long postId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private HelpStatus status;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolved_by")
    private Long resolvedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected HelpRequestEntity() {}

    HelpRequestEntity(long postId, Instant now) {
        this.postId = postId;
        this.status = HelpStatus.UNRESOLVED;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public Long getPostId() { return postId; }
    public HelpStatus getStatus() { return status; }
    public Instant getResolvedAt() { return resolvedAt; }
    public Long getResolvedBy() { return resolvedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    /** UNRESOLVED → RESOLVED，唯一合法转移；没有反向方法，因此无法重开。 */
    public void resolve(long actorId, Instant now) {
        if (status == HelpStatus.RESOLVED) {
            throw new IllegalStateException("help request already resolved");
        }
        this.status = HelpStatus.RESOLVED;
        this.resolvedAt = now;
        this.resolvedBy = actorId;
        this.updatedAt = now;
    }
}
