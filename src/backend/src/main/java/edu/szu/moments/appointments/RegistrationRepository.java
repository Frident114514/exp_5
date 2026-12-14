package edu.szu.moments.appointments;

import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import edu.szu.moments.appointments.AppointmentModels.RegistrationStatus;

public interface RegistrationRepository extends JpaRepository<RegistrationEntity, Long> {
    Optional<RegistrationEntity> findByAppointmentIdAndApplicantId(long appointmentId, long applicantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RegistrationEntity r where r.id = :id and r.appointmentId = :appointmentId")
    Optional<RegistrationEntity> lockByIdAndAppointmentId(@Param("id") long id, @Param("appointmentId") long appointmentId);

    Page<RegistrationEntity> findByAppointmentIdOrderByCreatedAtDesc(long appointmentId, Pageable pageable);

    java.util.List<RegistrationEntity> findByAppointmentIdAndStatusIn(long appointmentId, java.util.Collection<RegistrationStatus> statuses);

    Page<RegistrationEntity> findByAppointmentIdAndStatusOrderByCreatedAtDesc(long appointmentId, RegistrationStatus status, Pageable pageable);
}