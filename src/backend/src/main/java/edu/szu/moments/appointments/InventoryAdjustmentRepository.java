package edu.szu.moments.appointments;

import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InventoryAdjustmentRepository extends JpaRepository<InventoryAdjustmentEntity, Long> {
    Page<InventoryAdjustmentEntity> findByAppointmentIdOrderByCreatedAtDesc(long appointmentId, Pageable pageable);
}