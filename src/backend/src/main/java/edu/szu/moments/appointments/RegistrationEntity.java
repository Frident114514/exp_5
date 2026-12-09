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
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "reviewed_at") private Instant reviewedAt;
    @Column(name = "cancelled_at") private Instant cancelledAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    @Version @Column(nullable = false) private long version;

    protected RegistrationEntity() {}
    public RegistrationEntity(long appointmentId, long applicantId, Instant now) {
        this.appointmentId = appointmentId;
        this.applicantId = applicantId;
        this.status = RegistrationStatus.PENDING;
        this.createdAt = now;
        this.updatedAt = now;
    }
    public Long getId() { return id; }
    public long getAppointmentId() { return appointmentId; }
    public long getApplicantId() { return applicantId; }
    public RegistrationStatus getStatus() { return status; }
    public CancelSource getCancelSource() { return cancelSource; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getReviewedAt() { return reviewedAt; }
    public Instant getCancelledAt() { return cancelledAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void reregister(Instant now) {
        status = RegistrationStatus.PENDING; cancelSource = null; createdAt = now;
        reviewedAt = null; cancelledAt = null; updatedAt = now;
    }
    public void approve(Instant now) { status = RegistrationStatus.APPROVED; reviewedAt = now; updatedAt = now; }
    public void reject(Instant now) { status = RegistrationStatus.REJECTED; reviewedAt = now; updatedAt = now; }
    public void cancel(CancelSource source, Instant now) { status = RegistrationStatus.CANCELLED; cancelSource = source; cancelledAt = now; updatedAt = now; }
}