package edu.szu.moments.appointments;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.appointments.AppointmentModels.*;
import edu.szu.moments.posts.PostAccess;
import edu.szu.moments.posts.PostModels.PostState;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AppointmentWorkflowTest {
    private static final Instant NOW = Instant.parse("2026-12-16T03:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void publishFullDeadlineAndResolvedStatusesAreNotMerged() {
        AppointmentEntity appointment = appointment(1, NOW.plusSeconds(60), NOW.plusSeconds(3600));
        assertEquals(VisibilityStatus.SCHEDULED, appointment.getVisibilityStatus());
        appointment.refreshStatus(NOW.plusSeconds(60));
        assertEquals(VisibilityStatus.PUBLIC, appointment.getVisibilityStatus());
        appointment.addPending(NOW.plusSeconds(61));
        appointment.approvePending(NOW.plusSeconds(62));
        appointment.refreshStatus(NOW.plusSeconds(62));
        assertEquals(BusinessStatus.FULL, appointment.getBusinessStatus());
        appointment.refreshStatus(NOW.plusSeconds(3600));
        assertEquals(BusinessStatus.DEADLINE_PASSED, appointment.getBusinessStatus());
        appointment.setHidden(true, NOW.plusSeconds(3601));
        assertEquals(VisibilityStatus.HIDDEN, appointment.getVisibilityStatus());
        appointment.setHidden(false, NOW.plusSeconds(3602));
        assertEquals(VisibilityStatus.PUBLIC, appointment.getVisibilityStatus());
        appointment.setManualBusinessStatus(BusinessStatus.RESOLVED, NOW.plusSeconds(3603));
        appointment.refreshStatus(NOW.plusSeconds(4000));
        assertEquals(BusinessStatus.RESOLVED, appointment.getBusinessStatus());
    }

    @Test
    void scheduledAppointmentIsHiddenFromAnonymousButVisibleToItsAuthor() {
        AppointmentEntity appointment = appointment(2, NOW.plusSeconds(3600), NOW.plusSeconds(7200));
        AppointmentRepository appointments = mock(AppointmentRepository.class);
        PostAccess postAccess = mock(PostAccess.class);
        AppointmentActorProvider actors = mock(AppointmentActorProvider.class);
        when(appointments.findById(10L)).thenReturn(Optional.of(appointment));
        when(postAccess.requireActiveForAppointment(10L)).thenReturn(new PostState(10, 1));
        when(actors.optionalUser()).thenReturn(null, new Actor(1, "owner", Role.USER));
        AppointmentService service = service(appointments, mock(RegistrationRepository.class),
            mock(InventoryAdjustmentRepository.class), mock(ItemInventoryRepository.class),
            mock(ItemInventoryAdjustmentRepository.class), postAccess, mock(ApplicantProfileReader.class), actors);
        ApiFailure hidden = assertThrows(ApiFailure.class, () -> service.detail(10));
        assertEquals(404, hidden.status().value());
        assertEquals(VisibilityStatus.SCHEDULED, service.detail(10).visibilityStatus());
    }

    @Test
    void pendingCancellationDoesNotReleaseSlotAndRepeatedCancelIsIdempotent() {
        AppointmentEntity appointment = appointment(1, NOW.minusSeconds(60), NOW.plusSeconds(3600));
        appointment.addPending(NOW);
        RegistrationEntity registration = registration(21, 10, 7);
        AppointmentRepository appointments = mock(AppointmentRepository.class);
        RegistrationRepository registrations = mock(RegistrationRepository.class);
        InventoryAdjustmentRepository adjustments = mock(InventoryAdjustmentRepository.class);
        AppointmentActorProvider actors = mock(AppointmentActorProvider.class);
        when(actors.requireUser()).thenReturn(new Actor(7, "applicant", Role.USER));
        when(appointments.lockById(10L)).thenReturn(Optional.of(appointment));
        when(appointments.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(registrations.lockByIdAndAppointmentId(21, 10)).thenReturn(Optional.of(registration));
        when(registrations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        AppointmentService service = service(appointments, registrations, adjustments,
            mock(ItemInventoryRepository.class), mock(ItemInventoryAdjustmentRepository.class),
            mock(PostAccess.class), mock(ApplicantProfileReader.class), actors);
        RegistrationView first = service.cancel(10, 21);
        assertEquals(RegistrationStatus.CANCELLED, first.status());
        assertEquals(CancelSource.APPLICANT, first.cancelSource());
        assertEquals(0, appointment.getPendingCount());
        assertEquals(1, appointment.getRemainingCount());
        RegistrationView second = service.cancel(10, 21);
        assertEquals(RegistrationStatus.CANCELLED, second.status());
        assertEquals(1, appointment.getRemainingCount());
        verify(registrations, times(1)).save(any());
        verifyNoInteractions(adjustments);
    }

    @Test
    void approvedCancellationFreesSlotAndCancelledApplicantCanRegisterAgain() {
        AppointmentEntity appointment = appointment(1, NOW.minusSeconds(60), NOW.plusSeconds(3600));
        appointment.addPending(NOW);
        appointment.approvePending(NOW);
        RegistrationEntity registration = registration(22, 10, 7);
        registration.approve(NOW);
        AppointmentRepository appointments = mock(AppointmentRepository.class);
        RegistrationRepository registrations = mock(RegistrationRepository.class);
        InventoryAdjustmentRepository adjustments = mock(InventoryAdjustmentRepository.class);
        PostAccess postAccess = mock(PostAccess.class);
        ApplicantProfileReader profiles = mock(ApplicantProfileReader.class);
        AppointmentActorProvider actors = mock(AppointmentActorProvider.class);
        when(actors.requireUser()).thenReturn(new Actor(7, "applicant", Role.USER));
        when(appointments.lockById(10L)).thenReturn(Optional.of(appointment));
        when(appointments.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(registrations.lockByIdAndAppointmentId(22, 10)).thenReturn(Optional.of(registration));
        when(registrations.findByAppointmentIdAndApplicantId(10, 7)).thenReturn(Optional.of(registration));
        when(registrations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(registrations.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(postAccess.requireVisible(10L)).thenReturn(new PostState(10, 1));
        when(profiles.find(7L)).thenReturn(Optional.of(
            new ApplicantProfile(7, "applicant", "申请人", Role.USER, "ACTIVE")));
        AppointmentService service = service(appointments, registrations, adjustments,
            mock(ItemInventoryRepository.class), mock(ItemInventoryAdjustmentRepository.class),
            postAccess, profiles, actors);
        service.cancel(10, 22);
        assertEquals(0, appointment.getApprovedCount());
        assertEquals(1, appointment.getRemainingCount());
        assertEquals(RegistrationStatus.CANCELLED, registration.getStatus());
        service.cancel(10, 22);
        assertEquals(1, appointment.getRemainingCount());
        RegistrationView again = service.register(10, new RegistrationRequest("重新报名"));
        assertEquals(RegistrationStatus.PENDING, again.status());
        assertEquals(1, appointment.getPendingCount());
        assertEquals(0, appointment.getApprovedCount());
        assertEquals(1, appointment.getRemainingCount());
        verify(adjustments, times(1)).save(any());
    }

    @Test
    void itemInventoryIsSeparateFromRegistrationCapacityAndCannotGoNegative() {
        AppointmentEntity appointment = appointment(2, NOW.minusSeconds(60), NOW.plusSeconds(3600));
        AppointmentRepository appointments = mock(AppointmentRepository.class);
        AppointmentActorProvider actors = mock(AppointmentActorProvider.class);
        ItemInventoryRepository itemInventories = mock(ItemInventoryRepository.class);
        ItemInventoryAdjustmentRepository itemInventoryAdjustments = mock(ItemInventoryAdjustmentRepository.class);
        AtomicReference<ItemInventoryEntity> stored = new AtomicReference<>();
        when(actors.requireUser()).thenReturn(new Actor(1, "owner", Role.USER));
        when(appointments.lockById(10L)).thenReturn(Optional.of(appointment));
        when(itemInventories.findById(10L)).thenAnswer(inv -> Optional.ofNullable(stored.get()));
        when(itemInventories.save(any())).thenAnswer(inv -> {
            ItemInventoryEntity saved = inv.getArgument(0);
            stored.set(saved);
            return saved;
        });
        AppointmentService service = service(appointments, mock(RegistrationRepository.class),
            mock(InventoryAdjustmentRepository.class), itemInventories, itemInventoryAdjustments,
            mock(PostAccess.class), mock(ApplicantProfileReader.class), actors);
        ApiFailure rejected = assertThrows(ApiFailure.class,
            () -> service.adjustItemInventory(10, new InventoryAdjustmentRequest(-1, "错误扣减")));
        assertEquals(409, rejected.status().value());
        assertEquals(2, appointment.getCapacity());
        assertEquals(2, appointment.getRemainingCount());
        verifyNoInteractions(itemInventoryAdjustments);
        ItemInventoryView adjusted = service.adjustItemInventory(10,
            new InventoryAdjustmentRequest(3, "补充物资"));
        assertEquals(3, adjusted.quantity());
        assertEquals(2, appointment.getCapacity());
        assertEquals(2, appointment.getRemainingCount());
        ArgumentCaptor<ItemInventoryAdjustmentEntity> log = ArgumentCaptor.forClass(ItemInventoryAdjustmentEntity.class);
        verify(itemInventoryAdjustments).save(log.capture());
        assertEquals(3, log.getValue().getDelta());
        assertEquals(0, log.getValue().getQuantityBefore());
        assertEquals(3, log.getValue().getQuantityAfter());
    }

    @Test
    void ownerRejectionDoesNotChangeRemainingAndApplicantCanApplyAgain() {
        AppointmentEntity appointment = appointment(1, NOW.minusSeconds(60), NOW.plusSeconds(3600));
        appointment.addPending(NOW);
        RegistrationEntity registration = registration(23, 10, 7);
        AppointmentRepository appointments = mock(AppointmentRepository.class);
        RegistrationRepository registrations = mock(RegistrationRepository.class);
        InventoryAdjustmentRepository adjustments = mock(InventoryAdjustmentRepository.class);
        PostAccess postAccess = mock(PostAccess.class);
        ApplicantProfileReader profiles = mock(ApplicantProfileReader.class);
        AppointmentActorProvider actors = mock(AppointmentActorProvider.class);
        when(actors.requireUser()).thenReturn(
            new Actor(1, "owner", Role.USER),
            new Actor(7, "applicant", Role.USER));
        when(appointments.lockById(10L)).thenReturn(Optional.of(appointment));
        when(appointments.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(registrations.lockByIdAndAppointmentId(23, 10)).thenReturn(Optional.of(registration));
        when(registrations.findByAppointmentIdAndApplicantId(10, 7)).thenReturn(Optional.of(registration));
        when(registrations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(registrations.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(postAccess.requireVisible(10L)).thenReturn(new PostState(10, 1));
        when(profiles.find(7L)).thenReturn(Optional.of(
            new ApplicantProfile(7, "applicant", "申请人", Role.USER, "ACTIVE")));
        AppointmentService service = service(appointments, registrations, adjustments,
            mock(ItemInventoryRepository.class), mock(ItemInventoryAdjustmentRepository.class),
            postAccess, profiles, actors);
        RegistrationView rejected = service.review(10, 23, new ReviewRequest("REJECT"));
        assertEquals(RegistrationStatus.REJECTED, rejected.status());
        assertEquals(0, appointment.getPendingCount());
        assertEquals(1, appointment.getRemainingCount());
        RegistrationView reapplied = service.register(10);
        assertEquals(RegistrationStatus.PENDING, reapplied.status());
        assertEquals(1, appointment.getPendingCount());
        assertEquals(1, appointment.getRemainingCount());
        verifyNoInteractions(adjustments);
    }

    private static AppointmentService service(
            AppointmentRepository appointments,
            RegistrationRepository registrations,
            InventoryAdjustmentRepository adjustments,
            ItemInventoryRepository itemInventories,
            ItemInventoryAdjustmentRepository itemInventoryAdjustments,
            PostAccess postAccess,
            ApplicantProfileReader profiles,
            AppointmentActorProvider actors) {
        return new AppointmentService(appointments, registrations, adjustments, itemInventories,
            itemInventoryAdjustments, postAccess, profiles, actors, new AppointmentLockRegistry(), CLOCK);
    }

    private static AppointmentEntity appointment(int capacity, Instant publishAt, Instant deadline) {
        AppointmentEntity appointment = new AppointmentEntity(10, 1, Kind.HELP_WANTED,
            publishAt, deadline, capacity, Conditions.empty(), NOW);
        setField(appointment, "id", 10L);
        return appointment;
    }

    private static RegistrationEntity registration(long id, long appointmentId, long applicantId) {
        RegistrationEntity registration = new RegistrationEntity(appointmentId, applicantId, NOW);
        setField(registration, "id", id);
        return registration;
    }

    private static void setField(Object target, String name, Object value) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
}
