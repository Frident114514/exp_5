package edu.szu.moments.appointments;

import jakarta.persistence.*;
import java.time.Instant;
import edu.szu.moments.appointments.AppointmentModels.*;

@Entity
@Table(name = "appointment_registrations", uniqueConstraints = @UniqueConstraint(name = "uq_appointment_applicant", columnNames = {"appointment_id", "applicant_id"}))
public class RegistrationEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "appointment_id", nullable = false) private long appointmentId;
    @Column(name = "applicant_id", nullable = false) private long applicantId;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16) private RegistrationStatus status;
    @Enumerated(EnumType.STRING) @Column(name = "cancel_source", length = 16) private CancelSource cancelSource;
    @Column(name = "condition_version", nullable = false) private int conditionVersion;
    @Column(name = "submitted_allowed_accounts", columnDefinition = "TEXT") private String submittedAllowedAccounts;
    @Column(name = "submitted_allowed_user_ids", columnDefinition = "TEXT") private String submittedAllowedUserIds;
    @Column(name = "submitted_condition_note", length = 500) private String submittedConditionNote;
    @Column(name = "applicant_note", length = 1000) private String applicantNote;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "reviewed_at") private Instant reviewedAt;
    @Column(name = "cancelled_at") private Instant cancelledAt;
    @Column(name = "close_reason", length = 200) private String closeReason;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    @Version @Column(nullable = false) private long version;

    protected RegistrationEntity() {}

    public RegistrationEntity(long appointmentId, long applicantId, Instant now) {
        this(appointmentId, applicantId, 1, Conditions.empty(), null, now);
    }

    public RegistrationEntity(long appointmentId, long applicantId, int conditionVersion,
                              Conditions conditions, String applicantNote, Instant now) {
        this.appointmentId = appointmentId;
        this.applicantId = applicantId;
        this.status = RegistrationStatus.PENDING;
        this.createdAt = now;
        this.updatedAt = now;
        writeConditionSnapshot(conditionVersion, conditions, applicantNote);
    }

    public Long getId() { return id; }
    public long getAppointmentId() { return appointmentId; }
    public long getApplicantId() { return applicantId; }
    public RegistrationStatus getStatus() { return status; }
    public CancelSource getCancelSource() { return cancelSource; }
    public int getConditionVersion() { return conditionVersion; }
    public String getApplicantNote() { return applicantNote; }
    public String getCloseReason() { return closeReason; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getReviewedAt() { return reviewedAt; }
    public Instant getCancelledAt() { return cancelledAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public Conditions submittedConditions() {
        return AppointmentConditionsCodec.decode(
            submittedAllowedAccounts, submittedAllowedUserIds, submittedConditionNote);
    }

    public void reregister(int version, Conditions conditions, String submittedNote, Instant now) {
        status = RegistrationStatus.PENDING;
        cancelSource = null;
        createdAt = now;
        reviewedAt = null;
        cancelledAt = null;
        closeReason = null;
        updatedAt = now;
        writeConditionSnapshot(version, conditions, submittedNote);
    }

    public void approve(Instant now) {
        status = RegistrationStatus.APPROVED;
        reviewedAt = now;
        closeReason = null;
        updatedAt = now;
    }

    public void reject(Instant now) {
        status = RegistrationStatus.REJECTED;
        reviewedAt = now;
        closeReason = null;
        updatedAt = now;
    }

    public void cancel(CancelSource source, Instant now) {
        status = RegistrationStatus.CANCELLED;
        cancelSource = source;
        cancelledAt = now;
        closeReason = null;
        updatedAt = now;
    }

    /** 截止、关闭或解决时关闭待审核申请，并保存可展示的原因。 */
    public void close(String reason, Instant now) {
        status = RegistrationStatus.CLOSED;
        closeReason = reason;
        updatedAt = now;
    }

    private void writeConditionSnapshot(int version, Conditions conditions, String submittedNote) {
        Conditions value = conditions == null ? Conditions.empty() : conditions;
        this.conditionVersion = Math.max(1, version);
        this.submittedAllowedAccounts = AppointmentConditionsCodec.encodeAccounts(value.allowedAccounts());
        this.submittedAllowedUserIds = AppointmentConditionsCodec.encodeUserIds(value.allowedUserIds());
        this.submittedConditionNote = value.conditionNote();
        this.applicantNote = submittedNote;
    }
}
