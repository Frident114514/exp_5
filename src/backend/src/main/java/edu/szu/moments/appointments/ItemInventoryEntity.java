package edu.szu.moments.appointments;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "appointment_item_inventories")
public class ItemInventoryEntity {
    @Id
    @Column(name = "appointment_id")
    private long appointmentId;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected ItemInventoryEntity() {}

    public ItemInventoryEntity(long appointmentId, Instant now) {
        this.appointmentId = appointmentId;
        this.quantity = 0;
        this.updatedAt = now;
    }

    public long getAppointmentId() { return appointmentId; }
    public int getQuantity() { return quantity; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void apply(int delta, Instant now) {
        int next = quantity + delta;
        if (next < 0) throw new IllegalArgumentException("Item inventory cannot be negative");
        quantity = next;
        updatedAt = now;
    }
}
