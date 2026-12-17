package edu.szu.moments.appointments;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ItemInventoryRepository extends JpaRepository<ItemInventoryEntity, Long> {
    List<ItemInventoryEntity> findByAppointmentIdIn(Collection<Long> appointmentIds);
}
