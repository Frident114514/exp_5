package edu.szu.moments.appointments;

import jakarta.persistence.*;
import java.time.Instant;
import edu.szu.moments.appointments.AppointmentModels.InventorySource;

@Entity
@Table(name = "appointment_inventory_adjustments")
public class InventoryAdjustmentEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "appointment_id", nullable = false) private long appointmentId;
    @Column(nullable = false) private int delta;
    @Column(name = "remaining_before", nullable = false) private int remainingBefore;
    @Column(name = "remaining_after", nullable = false) private int remainingAfter;
    @Column(nullable = false, length = 200) private String reason;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 32) private InventorySource source;
    @Column(name = "source_id") private Long sourceId;
    @Column(name = "operator_id", nullable = false) private long operatorId;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected InventoryAdjustmentEntity() {}
    public InventoryAdjustmentEntity(long appointmentId, int before, int after, String reason,
                                     InventorySource source, Long sourceId, long operatorId, Instant now) {
        this.appointmentId = appointmentId; this.delta = after - before; this.remainingBefore = before;
        this.remainingAfter = after; this.reason = reason; this.source = source; this.sourceId = sourceId;
        this.operatorId = operatorId; this.createdAt = now;
    }
    public Long getId() { return id; }
    public int getDelta() { return delta; }
    public int getRemainingBefore() { return remainingBefore; }
    public int getRemainingAfter() { return remainingAfter; }
    public String getReason() { return reason; }
    public InventorySource getSource() { return source; }
    public Long getSourceId() { return sourceId; }
    public long getOperatorId() { return operatorId; }
    public Instant getCreatedAt() { return createdAt; }
}