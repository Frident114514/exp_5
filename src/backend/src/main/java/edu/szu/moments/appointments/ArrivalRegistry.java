package edu.szu.moments.appointments;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;

import edu.szu.moments.api.PageData;
import edu.szu.moments.appointments.AppointmentModels.AttendanceView;

/**
 * M07 互助模块实现的到位登记端口。
 * 预约为独立测试装配时没有该 bean，此时到位人数按 0 计算，既有 16 项基线不受影响。
 */
public interface ArrivalRegistry {
    int arrivedCount(long appointmentId);

    Map<Long, Integer> arrivedCounts(Collection<Long> appointmentIds);

    /** 幂等登记：已存在时 created=false 并返回原记录。 */
    AttendanceResult mark(long appointmentId, long postId, long userId, long markedBy, Instant now);

    PageData<AttendanceView> list(long appointmentId, int page, int pageSize);

    record AttendanceResult(AttendanceView view, boolean created) {}
}
