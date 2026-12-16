package edu.szu.moments.appointments;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ItemInventoryAdjustmentRepository extends JpaRepository<ItemInventoryAdjustmentEntity, Long> {
    Page<ItemInventoryAdjustmentEntity> findByAppointmentIdOrderByCreatedAtDesc(long appointmentId, Pageable pageable);
}
