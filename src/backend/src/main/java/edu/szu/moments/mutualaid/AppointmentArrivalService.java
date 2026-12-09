package edu.szu.moments.mutualaid;

import java.time.Instant;
import java.util.*;

import edu.szu.moments.api.PageData;
import edu.szu.moments.appointments.AppointmentModels.AttendanceView;
import edu.szu.moments.appointments.ArrivalRegistry;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 用 appointment_attendance 唯一键保证同一人只记一次到位，并写一条操作记录。 */
@Service
public class AppointmentArrivalService implements ArrivalRegistry {
    private final AttendanceRepository attendance;
    private final OperationLogger logger;

    public AppointmentArrivalService(AttendanceRepository attendance, OperationLogger logger) {
        this.attendance = attendance;
        this.logger = logger;
    }

    @Override
    @Transactional(readOnly = true)
    public int arrivedCount(long appointmentId) {
        return attendance.countByAppointmentId(appointmentId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Integer> arrivedCounts(Collection<Long> appointmentIds) {
        if (appointmentIds == null || appointmentIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> counts = new HashMap<>();
        for (Object[] row : attendance.countByAppointmentIds(appointmentIds)) {
            counts.put((Long) row[0], ((Number) row[1]).intValue());
        }
        return counts;
    }

    @Override
    @Transactional
    public AttendanceResult mark(long appointmentId, long postId, long userId, long markedBy, Instant now) {
        boolean created = false;
        if (!attendance.existsByAppointmentIdAndUserId(appointmentId, userId)) {
            try {
                attendance.saveAndFlush(new AttendanceEntity(appointmentId, userId, markedBy, now));
                created = true;
            } catch (DataIntegrityViolationException concurrentInsert) {
                created = false; // 并发重复登记由唯一键兜底，视为幂等
            }
        }
        AttendanceEntity entity = attendance.findByAppointmentIdAndUserId(appointmentId, userId)
            .orElseThrow(() -> new IllegalStateException("到位记录写入后不可见"));
        if (created) {
            logger.record(postId, markedBy, "MARK_ARRIVED", null, null,
                "appointmentId=" + appointmentId + ", userId=" + userId, now);
        }
        return new AttendanceResult(view(entity), created);
    }

    @Override
    @Transactional(readOnly = true)
    public PageData<AttendanceView> list(long appointmentId, int page, int pageSize) {
        var result = attendance.findByAppointmentIdOrderByCreatedAtAscIdAsc(appointmentId,
            org.springframework.data.domain.PageRequest.of(page - 1, pageSize));
        return new PageData<>(result.getContent().stream().map(this::view).toList(),
            result.getNumber() + 1, result.getSize(), result.getTotalElements());
    }

    private AttendanceView view(AttendanceEntity entity) {
        return new AttendanceView(entity.getAppointmentId(), entity.getUserId(), entity.getMarkedBy(),
            entity.getCreatedAt());
    }
}
