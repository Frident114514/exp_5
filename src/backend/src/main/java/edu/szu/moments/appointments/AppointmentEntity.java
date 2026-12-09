package edu.szu.moments.appointments;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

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
        setConditions(conditions);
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
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public Conditions conditions() {
        return new Conditions(parseAccounts(allowedAccounts), parseIds(allowedUserIds), conditionNote);
    }

    public void setConditions(Conditions conditions) {
        Conditions value = conditions == null ? Conditions.empty() : conditions;
        this.allowedAccounts = String.join("\n", value.allowedAccounts());
        this.allowedUserIds = value.allowedUserIds().stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        this.conditionNote = value.conditionNote();
    }

    public boolean matches(ApplicantProfile profile) {
        Conditions c = conditions();
        if (c.allowedAccounts().isEmpty() && c.allowedUserIds().isEmpty()) return true;
        return c.allowedAccounts().contains(profile.account()) || c.allowedUserIds().contains(profile.id());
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

    public void addPending(boolean holdsSlot, Instant now) {
        pendingCount++;
        if (holdsSlot) remainingCount--;
        touch(now);
        invariants();
    }

    public void approvePending(boolean holdsSlot, Instant now) {
        pendingCount--;
        approvedCount++;
        if (!holdsSlot) remainingCount--;
        touch(now);
        invariants();
    }

    public void rejectPending(boolean holdsSlot, Instant now) {
        pendingCount--;
        if (holdsSlot) remainingCount++;
        touch(now);
        invariants();
    }

    public void cancelPending(boolean holdsSlot, Instant now) {
        pendingCount--;
        if (holdsSlot) remainingCount++;
        touch(now);
        invariants();
    }

    public void cancelApproved(Instant now) {
        approvedCount--;
        remainingCount++;
        touch(now);
        invariants();
    }

    public int adjustInventory(int delta, boolean holdsSlot, Instant now) {
        int newCapacity = capacity + delta;
        int newRemaining = remainingCount + delta;
        if (newCapacity < 1 || newRemaining < 0 || newCapacity < approvedCount + (holdsSlot ? pendingCount : 0)) {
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

    private static List<String> parseAccounts(String value) {
        if (value == null || value.isBlank()) return List.of();
        List<String> result = new ArrayList<>();
        for (String item : value.split("\\n")) if (!item.isBlank()) result.add(item);
        return result;
    }

    private static List<Long> parseIds(String value) {
        if (value == null || value.isBlank()) return List.of();
        List<Long> result = new ArrayList<>();
        for (String item : value.split(",")) if (!item.isBlank()) result.add(Long.parseLong(item.trim()));
        return result;
    }
}