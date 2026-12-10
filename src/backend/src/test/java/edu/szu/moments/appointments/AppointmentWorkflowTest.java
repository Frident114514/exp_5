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
import org.mockito.ArgumentCaptor;

class AppointmentWorkflowTest {
    private static final Instant NOW = Instant.parse("2026-12-07T03:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void publishFullDeadlineAndResolvedStatusesAreNotMerged() {
        AppointmentEntity appointment = appointment(1, NOW.plusSeconds(60), NOW.plusSeconds(3600));

        assertEquals(VisibilityStatus.SCHEDULED, appointment.getVisibilityStatus());
        appointment.refreshStatus(NOW.plusSeconds(60));
        assertEquals(VisibilityStatus.PUBLIC, appointment.getVisibilityStatus());

        appointment.addPending(false, NOW.plusSeconds(61));
        appointment.approvePending(false, NOW.plusSeconds(62));
        appointment.refreshStatus(NOW.plusSeconds(62));
        assertEquals(BusinessStatus.FULL, appointment.getBusinessStatus());

        appointment.refreshStatus(NOW.plusSeconds(3600));
        assertEquals(VisibilityStatus.PUBLIC, appointment.getVisibilityStatus());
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
            mock(InventoryAdjustmentRepository.class), postAccess, mock(ApplicantProfileReader.class), actors, false);

        ApiFailure hidden = assertThrows(ApiFailure.class, () -> service.detail(10));
        assertEquals(404, hidden.status().value());
        assertEquals(VisibilityStatus.SCHEDULED, service.detail(10).visibilityStatus());
    }

    @Test
    void applicantCancellationReleasesHeldSlotAndRepeatedCancelIsIdempotent() {
        AppointmentEntity appointment = appointment(1, NOW.minusSeconds(60), NOW.plusSeconds(3600));
        appointment.addPending(true, NOW);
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
            mock(PostAccess.class), mock(ApplicantProfileReader.class), actors, true);

        RegistrationView first = service.cancel(10, 21);
        assertEquals(RegistrationStatus.CANCELLED, first.status());
        assertEquals(CancelSource.APPLICANT, first.cancelSource());
        assertEquals(0, appointment.getPendingCount());
        assertEquals(1, appointment.getRemainingCount());
        assertEquals(0, appointment.getApprovedCount());

        RegistrationView second = service.cancel(10, 21);
        assertEquals(RegistrationStatus.CANCELLED, second.status());
        assertEquals(1, appointment.getRemainingCount());
        verify(registrations, times(1)).save(any());
        ArgumentCaptor<InventoryAdjustmentEntity> log = ArgumentCaptor.forClass(InventoryAdjustmentEntity.class);
        verify(adjustments, times(1)).save(log.capture());
        assertEquals(InventorySource.CANCEL_PENDING, log.getValue().getSource());
        assertEquals(1, log.getValue().getDelta());
    }

    @Test
    void approvedCancellationFreesSlotAndCancelledApplicantCanRegisterAgain() {
        AppointmentEntity appointment = appointment(1, NOW.minusSeconds(60), NOW.plusSeconds(3600));
        appointment.addPending(false, NOW);
        appointment.approvePending(false, NOW);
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
            postAccess, profiles, actors, false);

        service.cancel(10, 22);
        assertEquals(0, appointment.getApprovedCount());
        assertEquals(1, appointment.getRemainingCount());
        assertEquals(RegistrationStatus.CANCELLED, registration.getStatus());

        RegistrationView again = service.register(10);
        assertEquals(RegistrationStatus.PENDING, again.status());
        assertEquals(1, appointment.getPendingCount());
        assertEquals(0, appointment.getApprovedCount());
        assertEquals(1, appointment.getRemainingCount());
        verify(adjustments, times(1)).save(any());
    }

    @Test
    void inventoryAdjustmentRejectsNegativeRemainingAndLogsAcceptedChange() {
        AppointmentEntity appointment = appointment(1, NOW.minusSeconds(60), NOW.plusSeconds(3600));
        AppointmentRepository appointments = mock(AppointmentRepository.class);
        InventoryAdjustmentRepository adjustments = mock(InventoryAdjustmentRepository.class);
        AppointmentActorProvider actors = mock(AppointmentActorProvider.class);
        when(actors.requireUser()).thenReturn(new Actor(1, "owner", Role.USER));
        when(appointments.lockById(10L)).thenReturn(Optional.of(appointment));
        when(appointments.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        AppointmentService service = service(appointments, mock(RegistrationRepository.class), adjustments,
            mock(PostAccess.class), mock(ApplicantProfileReader.class), actors, false);

        ApiFailure rejected = assertThrows(ApiFailure.class,
            () -> service.adjustInventory(10, new InventoryAdjustmentRequest(-1, "错误扣减")));
        assertEquals(409, rejected.status().value());
        assertEquals(1, appointment.getCapacity());
        assertEquals(1, appointment.getRemainingCount());
        verifyNoInteractions(adjustments);

        AppointmentView adjusted = service.adjustInventory(10,
            new InventoryAdjustmentRequest(2, "补充志愿名额"));
        assertEquals(3, adjusted.capacity());
        assertEquals(3, adjusted.remainingCount());
        ArgumentCaptor<InventoryAdjustmentEntity> log = ArgumentCaptor.forClass(InventoryAdjustmentEntity.class);
        verify(adjustments).save(log.capture());
        assertEquals(2, log.getValue().getDelta());
        assertEquals(1, log.getValue().getRemainingBefore());
        assertEquals(3, log.getValue().getRemainingAfter());
    }


    @Test
    void ownerRejectionReleasesHeldSlotAndApplicantCanApplyAgain() {
        AppointmentEntity appointment = appointment(1, NOW.minusSeconds(60), NOW.plusSeconds(3600));
        appointment.addPending(true, NOW);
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
            postAccess, profiles, actors, true);

        RegistrationView rejected = service.review(10, 23, new ReviewRequest("REJECT"));
        assertEquals(RegistrationStatus.REJECTED, rejected.status());
        assertEquals(0, appointment.getPendingCount());
        assertEquals(1, appointment.getRemainingCount());

        RegistrationView reapplied = service.register(10);
        assertEquals(RegistrationStatus.PENDING, reapplied.status());
        assertEquals(1, appointment.getPendingCount());
        assertEquals(0, appointment.getRemainingCount());
        verify(adjustments, times(2)).save(any());
    }
    private static AppointmentService service(
            AppointmentRepository appointments,
            RegistrationRepository registrations,
            InventoryAdjustmentRepository adjustments,
            PostAccess postAccess,
            ApplicantProfileReader profiles,
            AppointmentActorProvider actors,
            boolean pendingHoldsSlot) {
        return new AppointmentService(appointments, registrations, adjustments, postAccess, profiles,
            actors, new AppointmentLockRegistry(), CLOCK, pendingHoldsSlot);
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
