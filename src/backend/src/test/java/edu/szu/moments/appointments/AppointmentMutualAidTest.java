package edu.szu.moments.appointments;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.*;
import java.util.Optional;

import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.appointments.AppointmentModels.*;
import edu.szu.moments.posts.PostAccess;
import edu.szu.moments.posts.PostModels.PostState;
import org.junit.jupiter.api.Test;

/** M07 第三周对预约模块的增量：终态不可重开、失物状态、已到位与缺口字段。 */
class AppointmentMutualAidTest {
    private static final Instant NOW = Instant.parse("2026-12-09T03:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final AppointmentRepository appointments = mock(AppointmentRepository.class);
    private final RegistrationRepository registrations = mock(RegistrationRepository.class);
    private final InventoryAdjustmentRepository adjustments = mock(InventoryAdjustmentRepository.class);
    private final ItemInventoryRepository itemInventories = mock(ItemInventoryRepository.class);
    private final ItemInventoryAdjustmentRepository itemInventoryAdjustments = mock(ItemInventoryAdjustmentRepository.class);
    private final PostAccess postAccess = mock(PostAccess.class);
    private final ApplicantProfileReader profiles = mock(ApplicantProfileReader.class);
    private final AppointmentActorProvider actors = mock(AppointmentActorProvider.class);
    private final AppointmentLockRegistry locks = new AppointmentLockRegistry();

    @Test
    void closedOrResolvedAppointmentCannotBeReopened() {
        AppointmentEntity appointment = appointment(AppointmentModels.Kind.HELP_WANTED, 3);
        appointment.setManualBusinessStatus(BusinessStatus.RESOLVED, NOW);
        when(appointments.lockById(10L)).thenReturn(Optional.of(appointment));
        when(actors.requireUser()).thenReturn(new Actor(1, "owner", Role.USER));

        ApiFailure failure = assertThrows(ApiFailure.class,
            () -> service().setStatus(10, new StatusRequest(BusinessStatus.OPEN)));
        assertEquals(409, failure.status().value());
        assertTrue(failure.getMessage().contains("终态"));
        assertEquals(BusinessStatus.RESOLVED, appointment.getBusinessStatus());
    }

    @Test
    void lostFoundNeverBecomesFullOrDeadlinePassed() {
        AppointmentEntity appointment = appointment(AppointmentModels.Kind.LOST_FOUND, 1);
        appointment.refreshStatus(NOW.plus(Duration.ofDays(30)));
        assertEquals(BusinessStatus.OPEN, appointment.getBusinessStatus());

        appointment.setManualBusinessStatus(BusinessStatus.CLOSED, NOW);
        appointment.refreshStatus(NOW.plus(Duration.ofDays(60)));
        assertEquals(BusinessStatus.CLOSED, appointment.getBusinessStatus());
    }

    @Test
    void viewExposesRegistrationAndArrivalGaps() {
        AppointmentEntity appointment = appointment(AppointmentModels.Kind.HELP_WANTED, 3);
        org.springframework.test.util.ReflectionTestUtils.setField(appointment, "id", 10L);
        appointment.addPending(NOW);
        appointment.approvePending(NOW);
        appointment.addPending(NOW);
        appointment.approvePending(NOW);
        when(appointments.findById(10L)).thenReturn(Optional.of(appointment));
        when(postAccess.requireActiveForAppointment(10L)).thenReturn(new PostState(10, 1));
        when(actors.optionalUser()).thenReturn(null);
        ArrivalRegistry arrivals = mock(ArrivalRegistry.class);
        when(arrivals.arrivedCount(10L)).thenReturn(1);

        AppointmentService service = service();
        service.setArrivalRegistry(arrivals);
        AppointmentView view = service.detail(10);

        assertEquals(1, view.arrivedCount());
        assertEquals(1, view.registrationGap());
        assertEquals(2, view.arrivalGap());
        assertEquals(GapStatus.OPEN, view.gapStatus());
        assertEquals(2, view.approvedCount(), "旧字段保持不变");
        assertFalse(view.pendingHoldsSlot());
        assertEquals("审核通过后才占名额", view.slotPolicyNotice());
    }

    @Test
    void markingArrivedRequiresApprovedRegistration() {
        AppointmentEntity appointment = appointment(AppointmentModels.Kind.HELP_WANTED, 2);
        RegistrationEntity pending = mock(RegistrationEntity.class);
        when(pending.getStatus()).thenReturn(RegistrationStatus.PENDING);
        when(appointments.lockById(10L)).thenReturn(Optional.of(appointment));
        when(actors.requireUser()).thenReturn(new Actor(1, "owner", Role.USER));
        when(postAccess.requireVisible(10L)).thenReturn(new PostState(10, 1));
        when(registrations.findByAppointmentIdAndApplicantId(10L, 7L)).thenReturn(Optional.of(pending));

        ApiFailure failure = assertThrows(ApiFailure.class,
            () -> service().markArrived(10, new AttendanceMarkRequest(7L)));
        assertEquals(409, failure.status().value());
        assertTrue(failure.getMessage().contains("审核通过"));
    }

    @Test
    void markingArrivedIsRejectedForLostFound() {
        AppointmentEntity appointment = appointment(AppointmentModels.Kind.LOST_FOUND, 1);
        when(appointments.lockById(10L)).thenReturn(Optional.of(appointment));
        when(actors.requireUser()).thenReturn(new Actor(1, "owner", Role.USER));
        when(postAccess.requireVisible(10L)).thenReturn(new PostState(10, 1));

        ApiFailure failure = assertThrows(ApiFailure.class,
            () -> service().markArrived(10, new AttendanceMarkRequest(7L)));
        assertEquals(400, failure.status().value());
    }

    @Test
    void repeatedAttendanceMarkingIsIdempotent() {
        AppointmentEntity appointment = appointment(AppointmentModels.Kind.HELP_WANTED, 2);
        RegistrationEntity approved = mock(RegistrationEntity.class);
        when(approved.getStatus()).thenReturn(RegistrationStatus.APPROVED);
        when(appointments.lockById(10L)).thenReturn(Optional.of(appointment));
        when(actors.requireUser()).thenReturn(new Actor(1, "owner", Role.USER));
        when(postAccess.requireVisible(10L)).thenReturn(new PostState(10, 1));
        when(registrations.findByAppointmentIdAndApplicantId(10L, 7L)).thenReturn(Optional.of(approved));
        ArrivalRegistry arrivals = mock(ArrivalRegistry.class);
        AttendanceView attendance = new AttendanceView(10, 7, 1, NOW);
        when(arrivals.mark(10, 10, 7, 1, NOW))
            .thenReturn(new ArrivalRegistry.AttendanceResult(attendance, false));

        AppointmentService service = service();
        service.setArrivalRegistry(arrivals);
        AttendanceView first = service.markArrived(10, new AttendanceMarkRequest(7L));
        AttendanceView second = service.markArrived(10, new AttendanceMarkRequest(7L));

        assertEquals(attendance, first);
        assertEquals(attendance, second);
        verify(arrivals, times(2)).mark(10, 10, 7, 1, NOW);
    }

    private AppointmentService service() {
        return new AppointmentService(appointments, registrations, adjustments, itemInventories,
            itemInventoryAdjustments, postAccess, profiles, actors, locks, CLOCK);
    }

    private AppointmentEntity appointment(AppointmentModels.Kind kind, int capacity) {
        return new AppointmentEntity(10, 1, kind, NOW.minusSeconds(600), NOW.plusSeconds(3600),
            capacity, Conditions.empty(), NOW.minusSeconds(600));
    }
}
