package edu.szu.moments.mutualaid;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;

public interface AttendanceRepository extends JpaRepository<AttendanceEntity, Long> {
    boolean existsByAppointmentIdAndUserId(long appointmentId, long userId);

    Optional<AttendanceEntity> findByAppointmentIdAndUserId(long appointmentId, long userId);

    int countByAppointmentId(long appointmentId);

    @Query("select a.appointmentId, count(a) from AttendanceEntity a where a.appointmentId in :ids group by a.appointmentId")
    List<Object[]> countByAppointmentIds(@org.springframework.data.repository.query.Param("ids") Collection<Long> ids);

    Page<AttendanceEntity> findByAppointmentIdOrderByCreatedAtAscIdAsc(long appointmentId, Pageable pageable);
}
