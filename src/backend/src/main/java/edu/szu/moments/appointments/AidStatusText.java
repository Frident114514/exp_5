package edu.szu.moments.appointments;

import java.time.Instant;

import edu.szu.moments.appointments.AppointmentModels.BusinessStatus;
import edu.szu.moments.posts.PostEntity;
import edu.szu.moments.posts.PostStatus;

/**
 * M07 第 4 周：互助业务对外中文状态映射。
 * 内部 businessStatus 仍按 M06 规则保存；stateText 按确认口径计算，到期与已通过人数会即时反映，
 * 避免仅依赖可能尚未刷新的 business_status 列。
 */
public final class AidStatusText {
    private AidStatusText() {}

    public static String help(PostEntity.AidStatus status) {
        if (status == null) {
            return null;
        }
        return status == PostEntity.AidStatus.UNRESOLVED
            ? PostStatus.UNRESOLVED.label() : PostStatus.RESOLVED.label();
    }

    /** 缺人/失物的对外中文状态；普通动态返回 null。 */
    public static String appointment(PostEntity.Kind kind, BusinessStatus business,
                                     Integer approved, Integer capacity,
                                     Instant deadline, Instant now) {
        if (kind == null || business == null) {
            return null;
        }
        if (kind == PostEntity.Kind.LOST_FOUND) {
            return switch (business) {
                case CLOSED -> PostStatus.CLOSED.label();
                case RESOLVED -> PostStatus.FOUND.label();
                default -> PostStatus.SEARCHING.label();
            };
        }
        if (kind == PostEntity.Kind.HELP_WANTED) {
            if (business == BusinessStatus.CLOSED || business == BusinessStatus.RESOLVED
                    || business == BusinessStatus.DEADLINE_PASSED) {
                return PostStatus.ENDED.label();
            }
            if (deadline != null && now != null && !now.isBefore(deadline)) {
                return PostStatus.ENDED.label();
            }
            if (approved != null && capacity != null && approved >= capacity) {
                return PostStatus.FULL.label();
            }
            return PostStatus.RECRUITING.label();
        }
        return null;
    }

    /** M06 预约视图使用自己的 Kind 枚举；按名称映射到互助分类后复用同一口径。 */
    public static String appointment(AppointmentModels.Kind kind, BusinessStatus business,
                                     Integer approved, Integer capacity,
                                     Instant deadline, Instant now) {
        if (kind == null) {
            return null;
        }
        return appointment(kind == AppointmentModels.Kind.HELP_WANTED
            ? PostEntity.Kind.HELP_WANTED : PostEntity.Kind.LOST_FOUND,
            business, approved, capacity, deadline, now);
    }
}
