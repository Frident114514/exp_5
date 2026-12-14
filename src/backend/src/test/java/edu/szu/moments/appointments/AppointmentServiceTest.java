package edu.szu.moments.appointments;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.appointments.AppointmentModels.*;
import edu.szu.moments.posts.PostAccess;
import org.junit.jupiter.api.Test;

class AppointmentServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T03:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void pendingHoldsSlotAndRejectReleasesIt() {
        AppointmentEntity a = appointment(1);
        a.addPending(true, NOW);
        assertEquals(0, a.getRemainingCount());
        assertEquals(1, a.getPendingCount());
        a.rejectPending(true, NOW);
        assertEquals(1, a.getRemainingCount());
        assertEquals(0, a.getPendingCount());
    }

    @Test
    void pendingCanNotHoldSlotAndApprovalConsumesIt() {
        AppointmentEntity a = appointment(1);
        a.addPending(false, NOW);
        assertEquals(1, a.getRemainingCount());
        a.approvePending(false, NOW);
        assertEquals(0, a.getRemainingCount());
        assertEquals(1, a.getApprovedCount());
    }

    @Test
    void cancellingApprovedRegistrationReleasesExactlyOneSlot() {
        AppointmentEntity a = appointment(2);
        a.addPending(false, NOW);
        a.approvePending(false, NOW);
        assertEquals(1, a.getRemainingCount());
        a.cancelApproved(NOW);
        assertEquals(0, a.getApprovedCount());
        assertEquals(2, a.getRemainingCount());
    }

    @Test
    void inventoryAdjustmentNeverBecomesNegative() {
        AppointmentEntity a = appointment(1);
        a.addPending(false, NOW);
        a.approvePending(false, NOW);
        assertEquals(-1, a.adjustInventory(-1, false, NOW));
        assertEquals(1, a.getCapacity());
        assertEquals(0, a.getRemainingCount());
    }

    @Test
    void conditionUpdateRejectsExistingApplicantWhoNoLongerMatches() {
        AppointmentRepository appointments = mock(AppointmentRepository.class);
        RegistrationRepository registrations = mock(RegistrationRepository.class);
        InventoryAdjustmentRepository adjustments = mock(InventoryAdjustmentRepository.class);
        PostAccess postAccess = mock(PostAccess.class);
        ApplicantProfileReader profiles = mock(ApplicantProfileReader.class);
        AppointmentActorProvider actors = mock(AppointmentActorProvider.class);
        AppointmentLockRegistry locks = new AppointmentLockRegistry();
        AppointmentEntity a = appointment(2);
        RegistrationEntity r = mock(RegistrationEntity.class);
        when(actors.requireUser()).thenReturn(new Actor(1, "owner", Role.USER));
        when(appointments.lockById(10)).thenReturn(Optional.of(a));
        when(registrations.findByAppointmentIdAndStatusIn(eq(10L), anyCollection()))
            .thenReturn(List.of(r));
        when(r.getApplicantId()).thenReturn(7L);
        when(profiles.find(7L)).thenReturn(Optional.of(new ApplicantProfile(7, "user7", "u7", Role.USER, "ACTIVE")));
        AppointmentService service = new AppointmentService(appointments, registrations, adjustments,
            postAccess, profiles, actors, locks, CLOCK, false);

        UpdateRequest request = new UpdateRequest(null, null, null, List.of("someone_else"), null, null, null);
        ApiFailure failure = assertThrows(ApiFailure.class, () -> service.update(10, request));
        assertEquals(409, failure.status().value());
        assertTrue(failure.getMessage().contains("排除已有有效报名"));
    }

    @Test
    void concurrentReviewsCannotExceedCapacity() throws Exception {
        AppointmentRepository appointments = mock(AppointmentRepository.class);
        RegistrationRepository registrations = mock(RegistrationRepository.class);
        InventoryAdjustmentRepository adjustments = mock(InventoryAdjustmentRepository.class);
        PostAccess postAccess = mock(PostAccess.class);
        ApplicantProfileReader profiles = mock(ApplicantProfileReader.class);
        AppointmentActorProvider actors = mock(AppointmentActorProvider.class);
        AppointmentLockRegistry locks = new AppointmentLockRegistry();
        AppointmentEntity a = appointment(1);
        a.addPending(false, NOW);
        a.addPending(false, NOW);
        RegistrationEntity r1 = pendingRegistration(11, 10, 2);
        RegistrationEntity r2 = pendingRegistration(12, 10, 3);
        when(actors.requireUser()).thenReturn(new Actor(1, "owner", Role.USER));
        when(appointments.lockById(10)).thenReturn(Optional.of(a));
        when(appointments.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(registrations.lockByIdAndAppointmentId(11, 10)).thenReturn(Optional.of(r1));
        when(registrations.lockByIdAndAppointmentId(12, 10)).thenReturn(Optional.of(r2));
        when(registrations.save(any())).thenAnswer(inv -> inv.getArgument(0));
        AppointmentService service = new AppointmentService(appointments, registrations, adjustments,
            postAccess, profiles, actors, locks, CLOCK, false);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (long registrationId : List.of(11L, 12L)) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    service.review(10, registrationId, new ReviewRequest("APPROVE"));
                    successes.incrementAndGet();
                } catch (ApiFailure failure) {
                    if (failure.status().value() == 409) conflicts.incrementAndGet();
                    else throw failure;
                }
                return null;
            }));
        }
        ready.await();
        start.countDown();
        for (Future<?> future : futures) future.get(5, TimeUnit.SECONDS);
        pool.shutdownNow();

        assertEquals(1, successes.get());
        assertEquals(1, conflicts.get());
        assertEquals(1, a.getApprovedCount());
        assertEquals(0, a.getRemainingCount());
        assertTrue(a.getApprovedCount() <= a.getCapacity());
    }

    @Test
    void conditionsCanRestrictByVerifiedAccountOrUserId() {
        AppointmentEntity a = new AppointmentEntity(10, 1, Kind.HELP_WANTED, NOW.minusSeconds(60),
            NOW.plusSeconds(3600), 3, new Conditions(List.of("allowed_user"), List.of(9L), "仅限指定用户"), NOW);
        assertTrue(a.matches(new ApplicantProfile(7, "allowed_user", "n", Role.USER, "ACTIVE")));
        assertTrue(a.matches(new ApplicantProfile(9, "other", "n", Role.USER, "ACTIVE")));
        assertFalse(a.matches(new ApplicantProfile(8, "other", "n", Role.USER, "ACTIVE")));
    }

    private static AppointmentEntity appointment(int capacity) {
        AppointmentEntity appointment = new AppointmentEntity(10, 1, Kind.HELP_WANTED,
            NOW.minusSeconds(60), NOW.plusSeconds(3600), capacity, Conditions.empty(), NOW);
        try {
            var field = AppointmentEntity.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(appointment, 10L);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
        return appointment;
    }

    private static RegistrationEntity pendingRegistration(long id, long appointmentId, long applicantId) {
        RegistrationEntity r = mock(RegistrationEntity.class);
        when(r.getId()).thenReturn(id);
        when(r.getAppointmentId()).thenReturn(appointmentId);
        when(r.getApplicantId()).thenReturn(applicantId);
        when(r.getStatus()).thenReturn(RegistrationStatus.PENDING);
        return r;
    }
}