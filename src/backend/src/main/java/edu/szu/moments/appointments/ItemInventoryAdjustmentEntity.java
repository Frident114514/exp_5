package edu.szu.moments.appointments;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "appointment_item_inventory_adjustments")
public class ItemInventoryAdjustmentEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "appointment_id", nullable = false) private long appointmentId;
    @Column(nullable = false) private int delta;
    @Column(name = "quantity_before", nullable = false) private int quantityBefore;
    @Column(name = "quantity_after", nullable = false) private int quantityAfter;
    @Column(nullable = false, length = 200) private String reason;
    @Column(name = "operator_id", nullable = false) private long operatorId;
    @Column(name = "created_at", nullable = false) private Instant createdAt;

    protected ItemInventoryAdjustmentEntity() {}

    public ItemInventoryAdjustmentEntity(long appointmentId, int before, int after, String reason,
                                         long operatorId, Instant now) {
        this.appointmentId = appointmentId;
        this.delta = after - before;
        this.quantityBefore = before;
        this.quantityAfter = after;
        this.reason = reason;
        this.operatorId = operatorId;
        this.createdAt = now;
    }

    public Long getId() { return id; }
    public long getAppointmentId() { return appointmentId; }
    public int getDelta() { return delta; }
    public int getQuantityBefore() { return quantityBefore; }
    public int getQuantityAfter() { return quantityAfter; }
    public String getReason() { return reason; }
    public long getOperatorId() { return operatorId; }
    public Instant getCreatedAt() { return createdAt; }
}
