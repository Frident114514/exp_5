package edu.szu.moments.posts;

import java.util.List;
import java.util.Map;
import java.time.Instant;

public interface PublicPostQuery {
    enum Order {
        LATEST, HOT, RECOMMENDED;

        public static Order parse(String value) {
            try {
                return valueOf(value.strip().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException failure) {
                throw PostFailure.invalid("sort 须为 LATEST、HOT 或 RECOMMENDED");
            }
        }
    }

    record Options(Order order, Long viewer, boolean friendsOnly, boolean pendingParticipation, boolean unresolved,
                   String businessStatus) {
        public static Options latest() {
            return new Options(Order.LATEST, null, false, false, false, null);
        }
    }

    record Item(long id, long authorId, PostEntity.Kind kind) {}
    record Result(List<Item> items, long total) {}
    record AppointmentSummary(Instant publishAt, Instant deadline, int capacity, int remainingCount,
                              String visibilityStatus, String businessStatus) {}

    static String parseBusinessStatus(PostEntity.Kind kind, String input) {
        if (input == null || input.isBlank() || input.strip().equalsIgnoreCase("ALL")) return null;
        String status = input.strip().toUpperCase(java.util.Locale.ROOT);
        var allowed = kind == null ? java.util.Set.<String>of() : switch (kind) {
            case NORMAL -> java.util.Set.<String>of();
            case HELP -> java.util.Set.of("UNRESOLVED", "RESOLVED");
            case LOST_FOUND -> java.util.Set.of("OPEN", "RESOLVED", "CLOSED");
            case HELP_WANTED -> java.util.Set.of("OPEN", "FULL", "DEADLINE_PASSED", "CLOSED", "ENDED");
        };
        if (!allowed.contains(status)) throw PostFailure.invalid("业务状态不适用于所选动态类型");
        return status;
    }

    Result find(PostFilter filter, Options options);
    Map<Long, AppointmentSummary> appointmentSummaries(List<Long> postIds);
    PostEntity.Kind visibleKind(long id);
}
