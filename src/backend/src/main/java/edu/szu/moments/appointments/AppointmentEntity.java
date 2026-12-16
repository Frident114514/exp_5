package edu.szu.moments.appointments;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.Objects;
import edu.szu.moments.appointments.AppointmentModels.*;

@Entity
@Table(name = "appointments")
public class AppointmentEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "post_id", nullable = false, unique = true)
    private long postId;

    @Column(name = "author_id", nullable = false)
    private long authorId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Kind kind;

    @Column(name = "publish_at", nullable = false)
    private Instant publishAt;

    @Column(nullable = false)
    private Instant deadline;

    @Column(nullable = false)
    private int capacity;

    @Column(name = "approved_count", nullable = false)
    private int approvedCount;

    @Column(name = "pending_count", nullable = false)
    private int pendingCount;

    @Column(name = "remaining_count", nullable = false)
    private int remainingCount;

    @Enumerated(EnumType.STRING)
    @Column(name = "visibility_status", nullable = false, length = 20)
    private VisibilityStatus visibilityStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "business_status", nullable = false, length = 24)
    private BusinessStatus businessStatus;

    @Column(name = "allowed_accounts", columnDefinition = "TEXT")
    private String allowedAccounts;

    @Column(name = "allowed_user_ids", columnDefinition = "TEXT")
    private String allowedUserIds;

    @Column(name = "condition_note", length = 500)
    private String conditionNote;

    @Column(name = "condition_version", nullable = false)
    private int conditionVersion;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected AppointmentEntity() {}

    public AppointmentEntity(long postId, long authorId, Kind kind, Instant publishAt, Instant deadline,
                             int capacity, Conditions conditions, Instant now) {
        this.postId = postId;
        this.authorId = authorId;
        this.kind = kind;
        this.publishAt = publishAt;
        this.deadline = deadline;
        this.capacity = capacity;
        this.approvedCount = 0;
        this.pendingCount = 0;
        this.remainingCount = capacity;
        this.visibilityStatus = now.isBefore(publishAt) ? VisibilityStatus.SCHEDULED : VisibilityStatus.PUBLIC;
        this.businessStatus = BusinessStatus.OPEN;
        this.conditionVersion = 1;
        writeConditions(conditions);
        this.createdAt = now;
        this.updatedAt = now;
    }

    public Long getId() { return id; }
    public long getPostId() { return postId; }
    public long getAuthorId() { return authorId; }
    public Kind getKind() { return kind; }
    public Instant getPublishAt() { return publishAt; }
    public Instant getDeadline() { return deadline; }
    public int getCapacity() { return capacity; }
    public int getApprovedCount() { return approvedCount; }
    public int getPendingCount() { return pendingCount; }
    public int getRemainingCount() { return remainingCount; }
    public VisibilityStatus getVisibilityStatus() { return visibilityStatus; }
    public BusinessStatus getBusinessStatus() { return businessStatus; }
    public String getConditionNote() { return conditionNote; }
    public int getConditionVersion() { return conditionVersion; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public Conditions conditions() {
        return AppointmentConditionsCodec.decode(allowedAccounts, allowedUserIds, conditionNote);
    }

    /** 条件变更只影响后续新报名；已有报名保留各自提交时的快照。 */
    public boolean setConditions(Conditions conditions, Instant now) {
        Conditions value = conditions == null ? Conditions.empty() : conditions;
        String nextAccounts = AppointmentConditionsCodec.encodeAccounts(value.allowedAccounts());
        String nextUserIds = AppointmentConditionsCodec.encodeUserIds(value.allowedUserIds());
        String nextNote = value.conditionNote();
        if (Objects.equals(allowedAccounts, nextAccounts)
                && Objects.equals(allowedUserIds, nextUserIds)
                && Objects.equals(conditionNote, nextNote)) {
            return false;
        }
        writeConditions(value);
        conditionVersion++;
        touch(now);
        return true;
    }

    public void updateWindow(Instant publishAt, Instant deadline, Instant now) {
        this.publishAt = publishAt;
        this.deadline = deadline;
        touch(now);
    }

    public void updateCapacity(int capacity, int remaining, Instant now) {
        this.capacity = capacity;
        this.remainingCount = remaining;
        touch(now);
    }

    public void setHidden(boolean hidden, Instant now) {
        this.visibilityStatus = hidden ? VisibilityStatus.HIDDEN
            : now.isBefore(publishAt) ? VisibilityStatus.SCHEDULED : VisibilityStatus.PUBLIC;
        touch(now);
    }

    /** CLOSED / RESOLVED 为终态，不可重开。 */
    public boolean isTerminal() {
        return businessStatus == BusinessStatus.CLOSED || businessStatus == BusinessStatus.RESOLVED;
    }

    public void setManualBusinessStatus(BusinessStatus status, Instant now) {
        this.businessStatus = status;
        touch(now);
    }

    public boolean refreshStatus(Instant now) {
        BusinessStatus beforeBusiness = businessStatus;
        VisibilityStatus beforeVisibility = visibilityStatus;
        if (visibilityStatus != VisibilityStatus.HIDDEN) {
            visibilityStatus = now.isBefore(publishAt) ? VisibilityStatus.SCHEDULED : VisibilityStatus.PUBLIC;
        }
        if (businessStatus != BusinessStatus.CLOSED && businessStatus != BusinessStatus.RESOLVED) {
            if (kind == Kind.LOST_FOUND) {
                // 失物不使用 FULL / DEADLINE_PASSED；只在作者操作时进入 RESOLVED / CLOSED。
                businessStatus = BusinessStatus.OPEN;
            } else if (!now.isBefore(deadline)) businessStatus = BusinessStatus.DEADLINE_PASSED;
            else if (remainingCount <= 0) businessStatus = BusinessStatus.FULL;
            else businessStatus = BusinessStatus.OPEN;
        }
        return beforeBusiness != businessStatus || beforeVisibility != visibilityStatus;
    }

    /** 待审核固定不占名额。 */
    public void addPending(Instant now) {
        pendingCount++;
        touch(now);
        invariants();
    }

    /** 只有审核通过时才扣减剩余名额。 */
    public void approvePending(Instant now) {
        if (pendingCount < 1 || remainingCount < 1 || approvedCount >= capacity) {
            throw new IllegalStateException("No pending registration or slot available");
        }
        pendingCount--;
        approvedCount++;
        remainingCount--;
        touch(now);
        invariants();
    }

    public void rejectPending(Instant now) {
        if (pendingCount < 1) throw new IllegalStateException("No pending registration");
        pendingCount--;
        touch(now);
        invariants();
    }

    /** 待审核取消只关闭申请，不改变剩余名额。 */
    public void cancelPending(Instant now) {
        if (pendingCount < 1) throw new IllegalStateException("No pending registration");
        pendingCount--;
        touch(now);
        invariants();
    }

    /** 截止/关闭时批量关闭待审核申请，只减少待审核数，不改变剩余名额。 */
    public void closePending(Instant now) {
        if (pendingCount > 0) pendingCount--;
        touch(now);
        invariants();
    }

    /** 已通过报名取消/退出后释放一个名额，最多恢复到容量上限。 */
    public void cancelApproved(Instant now) {
        if (approvedCount < 1) throw new IllegalStateException("No approved registration");
        approvedCount--;
        remainingCount = Math.min(capacity, remainingCount + 1);
        touch(now);
        invariants();
    }

    /** 调整报名名额；人数上限不得低于已通过人数，剩余名额不得为负。 */
    public int adjustCapacity(int delta, Instant now) {
        int newCapacity = capacity + delta;
        int newRemaining = remainingCount + delta;
        if (newCapacity < 1 || newRemaining < 0 || newCapacity < approvedCount) {
            return -1;
        }
        capacity = newCapacity;
        remainingCount = newRemaining;
        touch(now);
        invariants();
        return newRemaining;
    }

    public void touch(Instant now) { this.updatedAt = now; }

    public void invariants() {
        if (capacity < 1 || approvedCount < 0 || pendingCount < 0 || remainingCount < 0
                || approvedCount > capacity || remainingCount > capacity) {
            throw new IllegalStateException("Appointment count invariant violated");
        }
    }

    private void writeConditions(Conditions conditions) {
        Conditions value = conditions == null ? Conditions.empty() : conditions;
        this.allowedAccounts = AppointmentConditionsCodec.encodeAccounts(value.allowedAccounts());
        this.allowedUserIds = AppointmentConditionsCodec.encodeUserIds(value.allowedUserIds());
        this.conditionNote = value.conditionNote();
    }
}
