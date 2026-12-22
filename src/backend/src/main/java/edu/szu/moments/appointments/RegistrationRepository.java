package edu.szu.moments.appointments;

import java.time.Instant;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import edu.szu.moments.appointments.AppointmentModels.Kind;
import edu.szu.moments.appointments.AppointmentModels.RegistrationStatus;

public interface RegistrationRepository extends JpaRepository<RegistrationEntity, Long> {
    Optional<RegistrationEntity> findByAppointmentIdAndApplicantId(long appointmentId, long applicantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RegistrationEntity r where r.id = :id and r.appointmentId = :appointmentId")
    Optional<RegistrationEntity> lockByIdAndAppointmentId(@Param("id") long id, @Param("appointmentId") long appointmentId);

    Page<RegistrationEntity> findByAppointmentIdOrderByCreatedAtDesc(long appointmentId, Pageable pageable);

    java.util.List<RegistrationEntity> findByAppointmentIdAndStatusIn(long appointmentId, java.util.Collection<RegistrationStatus> statuses);

    Page<RegistrationEntity> findByAppointmentIdAndStatusOrderByCreatedAtDesc(long appointmentId, RegistrationStatus status, Pageable pageable);

    Page<RegistrationEntity> findByApplicantIdOrderByUpdatedAtDescIdDesc(long applicantId, Pageable pageable);

    @Query("select distinct r.appointmentId from RegistrationEntity r, AppointmentEntity a "
        + "where r.appointmentId = a.id and r.status = :status and a.kind = :kind and a.deadline <= :now")
    java.util.List<Long> findAppointmentIdsWithPendingPastDeadline(@Param("status") RegistrationStatus status,
                                                                    @Param("kind") Kind kind,
                                                                    @Param("now") Instant now);
}
