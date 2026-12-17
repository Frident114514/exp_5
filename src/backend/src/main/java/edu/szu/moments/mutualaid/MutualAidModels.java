package edu.szu.moments.mutualaid;

import java.time.Instant;
import java.util.List;

import edu.szu.moments.appointments.AppointmentModels.BusinessStatus;
import edu.szu.moments.appointments.AppointmentModels.GapStatus;
import edu.szu.moments.posts.PostEntity;

/** 校园互助（求助 / 缺人 / 失物）对外模型。状态名称一经确认不再扩展，终态不可重开。 */
public final class MutualAidModels {
    private MutualAidModels() {}

    /** 求助状态，与 posts.aid_status 同义；缺人/失物不使用该字段。 */
    public enum HelpStatus { UNRESOLVED, RESOLVED }

    public record HelpRequestView(long postId, HelpStatus status, Instant resolvedAt, Long resolvedBy,
                                  Instant createdAt, Instant updatedAt, String statusText) {}

    /** 求助状态动作；只接受 RESOLVE，没有 REOPEN。 */
    public record HelpStatusRequest(String action) {}

    /** 失物状态动作：RESOLVE（已找回/已认领）或 CLOSE（关闭）。 */
    public record LostFoundStatusRequest(String action) {}

    public record BatchStatusRequest(List<Long> postIds) {}

    public record MutualAidPostView(long postId, long authorId, PostEntity.Kind kind, HelpStatus helpStatus,
                                    String aidStatus, Long appointmentId, BusinessStatus businessStatus,
                                    Integer capacity, Integer approvedCount, Integer arrivedCount,
                                    Integer registrationGap, Integer arrivalGap, GapStatus gapStatus,
                                    List<String> actions, String statusText) {}

    public record OperationLogView(long id, long postId, long actorId, String action, String fromStatus,
                                   String toStatus, String detail, Instant createdAt) {}

    public record AdminPostView(long postId, long authorId, PostEntity.Kind kind, HelpStatus helpStatus,
                                String aidStatus, Long appointmentId, BusinessStatus businessStatus,
                                Integer capacity, Integer approvedCount, Integer arrivedCount,
                                Integer registrationGap, Integer arrivalGap, GapStatus gapStatus,
                                Instant createdAt, Instant updatedAt, String statusText) {}
}
