package edu.szu.moments.mutualaid;

import java.time.Instant;
import jakarta.persistence.*;

/** 缺人“已到位”记录：每人每预约最多一行，重复标记幂等。 */
@Entity
@Table(name = "appointment_attendance",
    uniqueConstraints = @UniqueConstraint(name = "uq_attendance_appointment_user",
        columnNames = {"appointment_id", "user_id"}))
public class AttendanceEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "appointment_id", nullable = false)
    private long appointmentId;

    @Column(name = "user_id", nullable = false)
    private long userId;

    @Column(name = "marked_by", nullable = false)
    private long markedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AttendanceEntity() {}

    AttendanceEntity(long appointmentId, long userId, long markedBy, Instant now) {
        this.appointmentId = appointmentId;
        this.userId = userId;
        this.markedBy = markedBy;
        this.createdAt = now;
    }

    public Long getId() { return id; }
    public long getAppointmentId() { return appointmentId; }
    public long getUserId() { return userId; }
    public long getMarkedBy() { return markedBy; }
    public Instant getCreatedAt() { return createdAt; }
}
