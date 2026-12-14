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

    record Options(Order order, Long viewer, boolean friendsOnly, boolean pendingParticipation, boolean unresolved) {
        public static Options latest() {
            return new Options(Order.LATEST, null, false, false, false);
        }
    }

    record Item(long id, long authorId, PostEntity.Kind kind) {}
    record Result(List<Item> items, long total) {}
    record AppointmentSummary(Instant publishAt, Instant deadline, int capacity, int remainingCount) {}

    Result find(PostFilter filter, Options options);
    Map<Long, AppointmentSummary> appointmentSummaries(List<Long> postIds);
    PostEntity.Kind visibleKind(long id);
}
