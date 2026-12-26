package edu.szu.moments.appointments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** 第6周白盒证据：AppointmentEntity.approvePending 的 4 条独立路径。 */
class AppointmentInvariantWhiteBoxTest {
    private static final Instant NOW = Instant.parse("2026-12-26T08:00:00Z");

    @Test
    void path1RejectsWhenPendingCountIsZero() {
        AppointmentEntity appointment = appointmentWithCapacityOne();

        assertThatThrownBy(() -> appointment.approvePending(NOW))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("No pending registration or slot available");
        assertThat(appointment.getPendingCount()).isZero();
        assertThat(appointment.getApprovedCount()).isZero();
        assertThat(appointment.getRemainingCount()).isEqualTo(1);
    }

    @Test
    void path2RejectsWhenRemainingCountIsZero() {
        AppointmentEntity appointment = appointmentWithCapacityOne();
        appointment.addPending(NOW);
        appointment.approvePending(NOW);
        appointment.addPending(NOW);

        assertThatThrownBy(() -> appointment.approvePending(NOW))
            .isInstanceOf(IllegalStateException.class);
        assertThat(appointment.getPendingCount()).isEqualTo(1);
        assertThat(appointment.getApprovedCount()).isEqualTo(1);
        assertThat(appointment.getRemainingCount()).isZero();
    }

    @Test
    void path3RejectsWhenApprovedCountReachedCapacity() {
        AppointmentEntity appointment = appointmentWithCapacityOne();
        appointment.addPending(NOW);
        appointment.approvePending(NOW);
        appointment.addPending(NOW);
        setField(appointment, "remainingCount", 1);

        assertThatThrownBy(() -> appointment.approvePending(NOW))
            .isInstanceOf(IllegalStateException.class);
        assertThat(appointment.getPendingCount()).isEqualTo(1);
        assertThat(appointment.getApprovedCount()).isEqualTo(1);
        assertThat(appointment.getRemainingCount()).isEqualTo(1);
    }

    @Test
    void path4ConsumesOneSlotAndLeavesCountsConsistent() {
        AppointmentEntity appointment = appointmentWithCapacityOne();
        appointment.addPending(NOW);

        appointment.approvePending(NOW);

        assertThat(appointment.getPendingCount()).isZero();
        assertThat(appointment.getApprovedCount()).isEqualTo(1);
        assertThat(appointment.getRemainingCount()).isZero();
    }

    private static AppointmentEntity appointmentWithCapacityOne() {
        return new AppointmentEntity(9101, 1, AppointmentModels.Kind.HELP_WANTED,
            NOW.minusSeconds(600), NOW.plusSeconds(3600), 1,
            AppointmentModels.Conditions.empty(), NOW.minusSeconds(600));
    }

    private static void setField(Object target, String name, Object value) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
}
