package edu.szu.moments.appointments;

import java.time.Instant;
import java.util.List;

public final class AppointmentModels {
    private AppointmentModels() {}

    public enum Kind { HELP_WANTED, LOST_FOUND }
    public enum VisibilityStatus { SCHEDULED, PUBLIC, HIDDEN }
    public enum BusinessStatus { OPEN, FULL, DEADLINE_PASSED, CLOSED, RESOLVED }
    public enum RegistrationStatus { PENDING, APPROVED, REJECTED, CANCELLED }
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
        String registrationNotice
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
        Instant updatedAt
    ) {}

    /** 已到位登记请求；userId 必须已有 APPROVED 报名。 */
    public record AttendanceMarkRequest(Long userId) {}

    public record AttendanceView(long appointmentId, long userId, long markedBy, Instant createdAt) {}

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
}
