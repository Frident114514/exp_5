package edu.szu.moments.appointments;

import java.time.Instant;
import java.util.List;

public final class AppointmentModels {
    private AppointmentModels() {}

    public enum Kind { HELP_WANTED, LOST_FOUND }
    public enum VisibilityStatus { SCHEDULED, PUBLIC, HIDDEN }
    public enum BusinessStatus { OPEN, FULL, DEADLINE_PASSED, CLOSED, RESOLVED }
    public enum RegistrationStatus { PENDING, APPROVED, REJECTED, CANCELLED, CLOSED }
    public enum CancelSource { APPLICANT, AUTHOR }
    public enum InventorySource {
        PENDING_HOLD, REVIEW_APPROVE, REVIEW_REJECT, CANCEL_PENDING, CANCEL_APPROVED, MANUAL_ADJUSTMENT
    }
    public enum Role { USER, ADMIN }
    /** 缺人缺口状态；以“已到位”为准，同时给出报名缺口与到位缺口。 */
    public enum GapStatus { OPEN, FILLED, COMPLETE, CLOSED, RESOLVED }

    public record Actor(long id, String account, Role role) {}
    public record ApplicantProfile(long id, String account, String nickname, Role role, String status) {}

    public record Conditions(List<String> allowedAccounts, List<Long> allowedUserIds, String conditionNote) {
        public static Conditions empty() { return new Conditions(List.of(), List.of(), null); }
    }

    public record CreateRequest(
        long postId,
        Kind kind,
        Instant publishAt,
        Instant deadline,
        int capacity,
        List<String> allowedAccounts,
        List<Long> allowedUserIds,
        String conditionNote
    ) {}

    public record UpdateRequest(
        Instant publishAt,
        Instant deadline,
        Integer capacity,
        List<String> allowedAccounts,
        List<Long> allowedUserIds,
        String conditionNote,
        Boolean hidden
    ) {}

    public record StatusRequest(BusinessStatus status) {}
    public record InventoryAdjustmentRequest(int delta, String reason) {}
    public record ReviewRequest(String action) {}
    /** 申请人填写的年级、专业、技能等人工审核资料；服务端只保存，不伪装成自动核实。 */
    public record RegistrationRequest(String applicantNote) {}

    public record AppointmentView(
        long id,
        long postId,
        long authorId,
        Kind kind,
        Instant publishAt,
        Instant deadline,
        int capacity,
        int approvedCount,
        int pendingCount,
        int remainingCount,
        VisibilityStatus visibilityStatus,
        BusinessStatus businessStatus,
        Conditions conditions,
        Instant createdAt,
        Instant updatedAt,
        int arrivedCount,
        int registrationGap,
        int arrivalGap,
        GapStatus gapStatus,
        int conditionVersion,
        int itemInventory,
        boolean pendingHoldsSlot,
        String slotPolicyNotice,
        String registrationNotice,
        String statusText,
        String postText
    ) {}

    public record RegistrationView(
        long id,
        long appointmentId,
        long applicantId,
        RegistrationStatus status,
        CancelSource cancelSource,
        Instant createdAt,
        Instant reviewedAt,
        Instant cancelledAt,
        Instant updatedAt,
        int conditionVersion,
        Conditions submittedConditions,
        String applicantNote,
        String closeReason
    ) {}

    /** 当前用户参与的预约，附带关联动态摘要与本人报名状态。 */
    public record AppointmentParticipationView(
        AppointmentView appointment,
        RegistrationView registration,
        String postText
    ) {}

    /** 已到位登记请求；userId 必须已有 APPROVED 报名。 */
    public record AttendanceMarkRequest(Long userId) {}

    public record AttendanceView(long appointmentId, long userId, long markedBy, Instant createdAt) {}

    /** 名额容量调整流水（旧 inventory-adjustments 路径兼容使用）。 */
    public record InventoryAdjustmentView(
        long id,
        int delta,
        int remainingBefore,
        int remainingAfter,
        String reason,
        InventorySource source,
        Long sourceId,
        long operatorId,
        Instant createdAt
    ) {}

    /** 物品剩余库存，与报名名额完全分开。 */
    public record ItemInventoryView(long appointmentId, int quantity, Instant updatedAt) {}

    public record ItemInventoryAdjustmentView(
        long id,
        long appointmentId,
        int delta,
        int quantityBefore,
        int quantityAfter,
        String reason,
        long operatorId,
        Instant createdAt
    ) {}
}
