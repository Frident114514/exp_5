package edu.szu.moments.appointments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import java.time.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.appointments.AppointmentModels.*;
import edu.szu.moments.posts.PostAccess;
import edu.szu.moments.posts.PostModels.PostState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest(properties = {
    "spring.flyway.enabled=false",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
@Import({AppointmentConfiguration.class, AppointmentService.class, AppointmentLockRegistry.class})
class AppointmentPersistenceIntegrationTest {
    private static final Instant NOW = Instant.now();

    @Autowired AppointmentService service;
    @Autowired AppointmentRepository appointments;
    @Autowired RegistrationRepository registrations;
    @Autowired ItemInventoryRepository itemInventories;
    @Autowired ItemInventoryAdjustmentRepository itemInventoryAdjustments;
    @Autowired JdbcTemplate db;
    @MockBean PostAccess postAccess;
    @MockBean ApplicantProfileReader profiles;
    @MockBean AppointmentActorProvider actors;

    @Test
    void realPersistenceFlowCoversApplyApproveAndCancelRelease() {
        AppointmentEntity appointment = appointments.saveAndFlush(new AppointmentEntity(
            100, 1, Kind.HELP_WANTED, NOW.minusSeconds(60), NOW.plusSeconds(3600),
            1, Conditions.empty(), NOW));
        when(postAccess.requireVisible(100)).thenReturn(new PostState(100, 1));
        when(profiles.find(7)).thenReturn(java.util.Optional.of(
            new ApplicantProfile(7, "applicant", "申请人", Role.USER, "ACTIVE")));
        when(actors.requireUser()).thenReturn(
            new Actor(7, "applicant", Role.USER),
            new Actor(1, "owner", Role.USER),
            new Actor(7, "applicant", Role.USER));

        RegistrationView applied = service.register(appointment.getId(), new RegistrationRequest("大二，熟悉摄影"));
        assertThat(applied.status()).isEqualTo(RegistrationStatus.PENDING);
        AppointmentEntity afterApply = appointments.findById(appointment.getId()).orElseThrow();
        assertThat(afterApply.getPendingCount()).isEqualTo(1);
        assertThat(afterApply.getRemainingCount()).isEqualTo(1);

        RegistrationView approved = service.review(appointment.getId(), applied.id(),
            new ReviewRequest("APPROVE"));
        assertThat(approved.status()).isEqualTo(RegistrationStatus.APPROVED);
        AppointmentEntity afterApprove = appointments.findById(appointment.getId()).orElseThrow();
        assertThat(afterApprove.getApprovedCount()).isEqualTo(1);
        assertThat(afterApprove.getPendingCount()).isZero();
        assertThat(afterApprove.getRemainingCount()).isZero();

        RegistrationView cancelled = service.cancel(appointment.getId(), applied.id());
        assertThat(cancelled.status()).isEqualTo(RegistrationStatus.CANCELLED);
        AppointmentEntity afterCancel = appointments.findById(appointment.getId()).orElseThrow();
        assertThat(afterCancel.getApprovedCount()).isZero();
        assertThat(afterCancel.getRemainingCount()).isEqualTo(1);
        assertThat(afterCancel.getBusinessStatus()).isEqualTo(BusinessStatus.OPEN);

        List<String> sources = db.queryForList(
            "select source from appointment_inventory_adjustments where appointment_id=? order by id",
            String.class, appointment.getId());
        assertThat(sources).containsExactly("REVIEW_APPROVE", "CANCEL_APPROVED");
        assertThat(registrations.findByAppointmentIdAndApplicantId(appointment.getId(), 7))
            .get().extracting(RegistrationEntity::getStatus).isEqualTo(RegistrationStatus.CANCELLED);
    }

    @Test
    void publicQueryUsesPostAndAuthorVisibilityAndPublishTime() {
        long activeAuthor = insertUser("active_author", "ACTIVE");
        long disabledAuthor = insertUser("disabled_author", "DISABLED");
        long visiblePost = insertPost(activeAuthor, "ACTIVE");
        long scheduledPost = insertPost(activeAuthor, "ACTIVE");
        long hiddenPost = insertPost(activeAuthor, "ACTIVE");
        long deletedPost = insertPost(activeAuthor, "DELETED");
        long disabledAuthorPost = insertPost(disabledAuthor, "ACTIVE");

        saveAppointment(visiblePost, activeAuthor, NOW.minusSeconds(60), false);
        saveAppointment(scheduledPost, activeAuthor, NOW.plusSeconds(3600), false);
        saveAppointment(hiddenPost, activeAuthor, NOW.minusSeconds(60), true);
        saveAppointment(deletedPost, activeAuthor, NOW.minusSeconds(60), false);
        saveAppointment(disabledAuthorPost, disabledAuthor, NOW.minusSeconds(60), false);

        Page<AppointmentEntity> page = appointments.findPublic(NOW, PageRequest.of(0, 10));
        assertThat(page.getContent()).extracting(AppointmentEntity::getPostId)
            .containsExactly(visiblePost);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentApprovalsOnPersistedAppointmentCannotExceedCapacity() throws Exception {
        AppointmentEntity appointment = appointments.saveAndFlush(new AppointmentEntity(
            300, 1, Kind.HELP_WANTED, NOW.minusSeconds(60), NOW.plusSeconds(3600),
            1, Conditions.empty(), NOW));
        when(postAccess.requireVisible(300)).thenReturn(new PostState(300, 1));
        when(profiles.find(7)).thenReturn(java.util.Optional.of(
            new ApplicantProfile(7, "applicant7", "申请人七", Role.USER, "ACTIVE")));
        when(profiles.find(8)).thenReturn(java.util.Optional.of(
            new ApplicantProfile(8, "applicant8", "申请人八", Role.USER, "ACTIVE")));
        when(actors.requireUser()).thenReturn(
            new Actor(7, "applicant7", Role.USER),
            new Actor(8, "applicant8", Role.USER));
        RegistrationView first = service.register(appointment.getId());
        RegistrationView second = service.register(appointment.getId());
        AppointmentEntity beforeReview = appointments.findById(appointment.getId()).orElseThrow();
        assertThat(beforeReview.getPendingCount()).isEqualTo(2);
        assertThat(beforeReview.getRemainingCount()).isEqualTo(1);
        reset(actors);
        when(actors.requireUser()).thenReturn(new Actor(1, "owner", Role.USER));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<Future<?>> futures = List.of(
            pool.submit(() -> approveConcurrently(appointment.getId(), first.id(),
                ready, start, successes, conflicts)),
            pool.submit(() -> approveConcurrently(appointment.getId(), second.id(),
                ready, start, successes, conflicts)));
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        for (Future<?> future : futures) future.get(15, TimeUnit.SECONDS);
        pool.shutdownNow();

        assertThat(successes.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(1);
        AppointmentEntity persisted = appointments.findById(appointment.getId()).orElseThrow();
        assertThat(persisted.getApprovedCount()).isEqualTo(1);
        assertThat(persisted.getPendingCount()).isEqualTo(1);
        assertThat(persisted.getRemainingCount()).isZero();
        assertThat(persisted.getApprovedCount()).isLessThanOrEqualTo(persisted.getCapacity());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void deadlineClosesPendingKeepsApprovedAndBlocksLaterApproval() {
        Instant now = Instant.now();
        AppointmentEntity appointment = new AppointmentEntity(
            400, 1, Kind.HELP_WANTED, now.minusSeconds(7200), now.minusSeconds(1),
            2, Conditions.empty(), now.minusSeconds(7200));
        appointment.addPending(now.minusSeconds(30));
        appointment.approvePending(now.minusSeconds(20));
        appointment.addPending(now.minusSeconds(10));
        appointment = appointments.saveAndFlush(appointment);
        RegistrationEntity approved = new RegistrationEntity(appointment.getId(), 7, 1, Conditions.empty(), null, now.minusSeconds(20));
        approved.approve(now.minusSeconds(20));
        approved = registrations.saveAndFlush(approved);
        RegistrationEntity pending = registrations.saveAndFlush(
            new RegistrationEntity(appointment.getId(), 8, 1, Conditions.empty(), "资料", now.minusSeconds(10)));

        int closed = service.closeExpiredPendingApplications();

        assertThat(closed).isEqualTo(1);
        RegistrationEntity pendingAfter = registrations.findById(pending.getId()).orElseThrow();
        assertThat(pendingAfter.getStatus()).isEqualTo(RegistrationStatus.CLOSED);
        assertThat(pendingAfter.getCloseReason()).contains("截止");
        assertThat(registrations.findById(approved.getId()).orElseThrow().getStatus())
            .isEqualTo(RegistrationStatus.APPROVED);
        AppointmentEntity persisted = appointments.findById(appointment.getId()).orElseThrow();
        assertThat(persisted.getBusinessStatus()).isEqualTo(BusinessStatus.DEADLINE_PASSED);
        assertThat(persisted.getApprovedCount()).isEqualTo(1);
        assertThat(persisted.getPendingCount()).isZero();
        assertThat(persisted.getRemainingCount()).isEqualTo(1);
    }

    @Test
    void conditionChangesOnlyApplyToNewRegistrationsAndKeepSnapshots() {
        AppointmentEntity appointment = appointments.saveAndFlush(new AppointmentEntity(
            500, 1, Kind.HELP_WANTED, NOW.minusSeconds(60), NOW.plusSeconds(3600), 2,
            new Conditions(List.of("old_condition"), List.of(), "旧条件：软件工程"), NOW));
        when(postAccess.requireVisible(500)).thenReturn(new PostState(500, 1));
        when(profiles.find(7)).thenReturn(java.util.Optional.of(
            new ApplicantProfile(7, "old_applicant", "申请人甲", Role.USER, "ACTIVE")));
        when(profiles.find(8)).thenReturn(java.util.Optional.of(
            new ApplicantProfile(8, "new_applicant", "申请人乙", Role.USER, "ACTIVE")));
        when(actors.requireUser()).thenReturn(new Actor(7, "old_applicant", Role.USER));
        RegistrationView old = service.register(appointment.getId(), new RegistrationRequest("旧版提交"));
        assertThat(old.conditionVersion()).isEqualTo(1);

        reset(actors);
        when(actors.requireUser()).thenReturn(new Actor(1, "owner", Role.USER));
        AppointmentView updated = service.update(appointment.getId(), new UpdateRequest(
            null, null, null, List.of("new_condition"), List.of(), "新条件：新闻传播", null));
        assertThat(updated.conditionVersion()).isEqualTo(2);

        reset(actors);
        when(actors.requireUser()).thenReturn(new Actor(8, "new_applicant", Role.USER));
        RegistrationView fresh = service.register(appointment.getId(), new RegistrationRequest("新版提交"));

        assertThat(fresh.conditionVersion()).isEqualTo(2);
        assertThat(fresh.submittedConditions().conditionNote()).isEqualTo("新条件：新闻传播");
        RegistrationEntity oldAfter = registrations.findById(old.id()).orElseThrow();
        assertThat(oldAfter.getConditionVersion()).isEqualTo(1);
        assertThat(oldAfter.submittedConditions().conditionNote()).isEqualTo("旧条件：软件工程");
    }

    @Test
    void itemInventoryPersistsSeparatelyAndRejectsNegativeStock() {
        AppointmentEntity appointment = appointments.saveAndFlush(new AppointmentEntity(
            600, 1, Kind.HELP_WANTED, NOW.minusSeconds(60), NOW.plusSeconds(3600),
            1, Conditions.empty(), NOW));
        when(actors.requireUser()).thenReturn(new Actor(1, "owner", Role.USER));

        ItemInventoryView added = service.adjustItemInventory(appointment.getId(),
            new InventoryAdjustmentRequest(2, "收到捐赠物资"));
        assertThat(added.quantity()).isEqualTo(2);
        assertThatThrownBy(() -> service.adjustItemInventory(appointment.getId(),
            new InventoryAdjustmentRequest(-3, "错误扣减"))).isInstanceOf(ApiFailure.class);

        AppointmentEntity persisted = appointments.findById(appointment.getId()).orElseThrow();
        assertThat(persisted.getCapacity()).isEqualTo(1);
        assertThat(persisted.getRemainingCount()).isEqualTo(1);
        assertThat(itemInventories.findById(appointment.getId()).orElseThrow().getQuantity()).isEqualTo(2);
        assertThat(itemInventoryAdjustments.findAll()).hasSize(1);
    }

    private Void approveConcurrently(long appointmentId, long registrationId,
                                     CountDownLatch ready, CountDownLatch start,
                                     AtomicInteger successes, AtomicInteger conflicts) throws Exception {
        ready.countDown();
        start.await();
        try {
            service.review(appointmentId, registrationId, new ReviewRequest("APPROVE"));
            successes.incrementAndGet();
        } catch (ApiFailure failure) {
            if (failure.status().value() == 409) conflicts.incrementAndGet();
            else throw failure;
        }
        return null;
    }

    private long insertUser(String account, String status) {
        db.update("insert into users (account,password_hash,nickname,role,status,token_version,created_at) "
                + "values (?,?,?,?,?,?,?)", account, "not-a-real-password-hash", account, "USER", status, 0,
            java.sql.Timestamp.from(NOW));
        return db.queryForObject("select id from users where account=?", Long.class, account);
    }

    private long insertPost(long authorId, String status) {
        db.update("insert into posts (author_id,text,status,created_at,updated_at) values (?,?,?,?,?)",
            authorId, "预约测试动态", status, java.sql.Timestamp.from(NOW), java.sql.Timestamp.from(NOW));
        return db.queryForObject("select max(id) from posts where author_id=?", Long.class, authorId);
    }

    private void saveAppointment(long postId, long authorId, Instant publishAt, boolean hidden) {
        AppointmentEntity appointment = new AppointmentEntity(postId, authorId, Kind.HELP_WANTED,
            publishAt, NOW.plusSeconds(7200), 2, Conditions.empty(), NOW);
        if (hidden) appointment.setHidden(true, NOW);
        appointments.saveAndFlush(appointment);
    }
}
