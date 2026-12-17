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
import edu.szu.moments.posts.PostModels.PostState;
import org.junit.jupiter.api.Test;

class AppointmentServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-16T03:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final AppointmentRepository appointments = mock(AppointmentRepository.class);
    private final RegistrationRepository registrations = mock(RegistrationRepository.class);
    private final InventoryAdjustmentRepository adjustments = mock(InventoryAdjustmentRepository.class);
    private final ItemInventoryRepository itemInventories = mock(ItemInventoryRepository.class);
    private final ItemInventoryAdjustmentRepository itemInventoryAdjustments = mock(ItemInventoryAdjustmentRepository.class);
    private final PostAccess postAccess = mock(PostAccess.class);
    private final ApplicantProfileReader profiles = mock(ApplicantProfileReader.class);
    private final AppointmentActorProvider actors = mock(AppointmentActorProvider.class);

    @Test
    void pendingDoesNotHoldSlotAndApprovalConsumesIt() {
        AppointmentEntity a = appointment(1);
        a.addPending(NOW);
        assertEquals(1, a.getPendingCount());
        assertEquals(1, a.getRemainingCount());
        a.approvePending(NOW);
        assertEquals(0, a.getPendingCount());
        assertEquals(1, a.getApprovedCount());
        assertEquals(0, a.getRemainingCount());
    }

    @Test
    void pendingCancellationDoesNotIncreaseRemainingSlot() {
        AppointmentEntity a = appointment(1);
        a.addPending(NOW);
        a.cancelPending(NOW);
        assertEquals(0, a.getPendingCount());
        assertEquals(1, a.getRemainingCount());
        assertEquals(0, a.getApprovedCount());
    }

    @Test
    void cancellingApprovedRegistrationReleasesExactlyOneSlot() {
        AppointmentEntity a = appointment(2);
        a.addPending(NOW);
        a.approvePending(NOW);
        assertEquals(1, a.getRemainingCount());
        a.cancelApproved(NOW);
        assertEquals(0, a.getApprovedCount());
        assertEquals(2, a.getRemainingCount());
    }

    @Test
    void capacityCannotDropBelowApprovedCount() {
        AppointmentEntity a = appointment(1);
        a.addPending(NOW);
        a.approvePending(NOW);
        assertEquals(-1, a.adjustCapacity(-1, NOW));
        assertEquals(1, a.getCapacity());
        assertEquals(0, a.getRemainingCount());
    }

    @Test
    void changingConditionsIncrementsVersionWithoutBlockingNewApplicants() {
        AppointmentEntity a = appointment(2);
        assertEquals(1, a.getConditionVersion());
        assertTrue(a.setConditions(new Conditions(List.of("someone_else"), List.of(), "年级、专业、技能由作者审核"), NOW));
        assertEquals(2, a.getConditionVersion());
        putAppointment(a);
        when(actors.requireUser()).thenReturn(new Actor(7, "any_applicant", Role.USER));
        when(postAccess.requireVisible(10L)).thenReturn(new PostState(10, 1));
        when(profiles.find(7L)).thenReturn(Optional.of(
            new ApplicantProfile(7, "any_applicant", "申请人", Role.USER, "ACTIVE")));
        when(registrations.findByAppointmentIdAndApplicantId(10, 7)).thenReturn(Optional.empty());
        when(registrations.saveAndFlush(any())).thenAnswer(inv -> {
            RegistrationEntity saved = inv.getArgument(0);
            putRegistrationId(saved, 31L);
            return saved;
        });

        RegistrationView view = service().register(10, new RegistrationRequest("软件工程大三，熟悉摄影"));

        assertEquals(RegistrationStatus.PENDING, view.status());
        assertEquals(2, view.conditionVersion());
        assertEquals("someone_else", view.submittedConditions().allowedAccounts().getFirst());
        assertEquals("软件工程大三，熟悉摄影", view.applicantNote());
        assertEquals(1, a.getPendingCount());
        assertEquals(2, a.getRemainingCount());
    }

    @Test
    void duplicateActiveRegistrationIsRejected() {
        AppointmentEntity a = appointment(2);
        putAppointment(a);
        RegistrationEntity existing = new RegistrationEntity(10, 7, NOW);
        when(actors.requireUser()).thenReturn(new Actor(7, "applicant", Role.USER));
        when(postAccess.requireVisible(10L)).thenReturn(new PostState(10, 1));
        when(profiles.find(7L)).thenReturn(Optional.of(
            new ApplicantProfile(7, "applicant", "申请人", Role.USER, "ACTIVE")));
        when(registrations.findByAppointmentIdAndApplicantId(10, 7)).thenReturn(Optional.of(existing));

        ApiFailure failure = assertThrows(ApiFailure.class, () -> service().register(10));
        assertEquals(409, failure.status().value());
        assertTrue(failure.getMessage().contains("审核"));
        assertEquals(0, a.getPendingCount());
    }

    @Test
    void approvalAfterDeadlineClosesPendingAndDoesNotConsumeSlot() {
        AppointmentEntity a = new AppointmentEntity(10, 1, Kind.HELP_WANTED,
            NOW.minusSeconds(7200), NOW.minusSeconds(1), 1, Conditions.empty(), NOW.minusSeconds(7200));
        putAppointment(a);
        a.addPending(NOW.minusSeconds(30));
        RegistrationEntity registration = registration(21, 10, 7);
        when(actors.requireUser()).thenReturn(new Actor(1, "owner", Role.USER));
        when(appointments.lockById(10L)).thenReturn(Optional.of(a));
        when(registrations.findByAppointmentIdAndStatusIn(eq(10L), anyCollection()))
            .thenReturn(List.of(registration));
        when(registrations.lockByIdAndAppointmentId(21, 10)).thenReturn(Optional.of(registration));

        ApiFailure failure = assertThrows(ApiFailure.class,
            () -> service().review(10, 21, new ReviewRequest("APPROVE")));

        assertEquals(409, failure.status().value());
        assertTrue(failure.getMessage().contains("待审核申请已关闭"));
        assertEquals(RegistrationStatus.CLOSED, registration.getStatus());
        assertNotNull(registration.getCloseReason());
        assertEquals(0, a.getApprovedCount());
        assertEquals(1, a.getRemainingCount());
    }

    @Test
    void concurrentReviewsCannotExceedCapacity() throws Exception {
        AppointmentEntity a = appointment(1);
        a.addPending(NOW);
        a.addPending(NOW);
        putAppointment(a);
        RegistrationEntity r1 = pendingRegistration(11, 10, 2);
        RegistrationEntity r2 = pendingRegistration(12, 10, 3);
        when(actors.requireUser()).thenReturn(new Actor(1, "owner", Role.USER));
        when(appointments.lockById(10)).thenReturn(Optional.of(a));
        when(appointments.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(registrations.lockByIdAndAppointmentId(11, 10)).thenReturn(Optional.of(r1));
        when(registrations.lockByIdAndAppointmentId(12, 10)).thenReturn(Optional.of(r2));
        when(registrations.save(any())).thenAnswer(inv -> inv.getArgument(0));
        AppointmentService service = service();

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

    private AppointmentService service() {
        return new AppointmentService(appointments, registrations, adjustments, itemInventories,
            itemInventoryAdjustments, postAccess, profiles, actors, new AppointmentLockRegistry(), CLOCK);
    }

    private static void putRegistrationId(RegistrationEntity registration, long id) {
        try {
            var field = RegistrationEntity.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(registration, id);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
    private void putAppointment(AppointmentEntity appointment) {
        try {
            var field = AppointmentEntity.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(appointment, 10L);
            when(appointments.lockById(10L)).thenReturn(Optional.of(appointment));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static AppointmentEntity appointment(int capacity) {
        AppointmentEntity appointment = new AppointmentEntity(10, 1, Kind.HELP_WANTED,
            NOW.minusSeconds(60), NOW.plusSeconds(3600), capacity, Conditions.empty(), NOW.minusSeconds(60));
        return appointment;
    }

    private static RegistrationEntity registration(long id, long appointmentId, long applicantId) {
        RegistrationEntity r = new RegistrationEntity(appointmentId, applicantId, NOW);
        try {
            var field = RegistrationEntity.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(r, id);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
        return r;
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
