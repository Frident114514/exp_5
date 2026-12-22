package edu.szu.moments.appointments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.appointments.AppointmentModels.*;
import edu.szu.moments.posts.PostAccess;
import edu.szu.moments.posts.PostModels.PostState;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * M06 第5周：容量 1/5/20 的并发报名、并发审核、重复操作、拒绝、取消释放、截止与条件快照。
 * 证据默认写入 target/m06-week5-evidence；设置 M06_WEEK5_EVIDENCE_DIR 可写回 tests/evidence。
 */
@DataJpaTest(properties = {
    "spring.flyway.enabled=false",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
@Import({AppointmentConfiguration.class, AppointmentService.class, AppointmentLockRegistry.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AppointmentWeek5ConcurrencyIntegrationTest {
    private static final int AUTHOR_ID = 1;
    private static final Instant BASE = Instant.now().minusSeconds(2);
    private static final String RUN_PREFIX = "M06-W5-LOCAL-H2";

    @Autowired AppointmentService service;
    @Autowired AppointmentRepository appointments;
    @Autowired RegistrationRepository registrations;
    @Autowired InventoryAdjustmentRepository adjustments;
    @Autowired ItemInventoryRepository itemInventories;
    @Autowired ItemInventoryAdjustmentRepository itemInventoryAdjustments;
    @MockBean PostAccess postAccess;
    @MockBean ApplicantProfileReader profiles;
    @MockBean AppointmentActorProvider actors;

    private final ThreadLocal<Actor> currentActor = new ThreadLocal<>();
    private final Map<String, Object> evidence = new LinkedHashMap<>();
    private final List<Map<String, Object>> capacityRows = new ArrayList<>();

    @BeforeEach
    void stubPorts() {
        reset(actors, profiles, postAccess);
        when(actors.requireUser()).thenAnswer(invocation -> {
            Actor actor = currentActor.get();
            if (actor == null) {
                throw new ApiFailure(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "测试线程未设置账号");
            }
            return actor;
        });
        when(actors.optionalUser()).thenAnswer(invocation -> currentActor.get());
        when(profiles.find(anyLong())).thenAnswer(invocation -> {
            long id = invocation.getArgument(0);
            return Optional.of(new ApplicantProfile(id, "m06_" + id, "M06并发测试" + id, Role.USER, "ACTIVE"));
        });
        when(postAccess.requireVisible(anyLong())).thenAnswer(invocation ->
            new PostState(invocation.getArgument(0), AUTHOR_ID));
        when(postAccess.requireActiveForAppointment(anyLong())).thenAnswer(invocation ->
            new PostState(invocation.getArgument(0), AUTHOR_ID));
        evidence.put("runId", RUN_PREFIX);
        evidence.put("generatedAt", Instant.now().toString());
        evidence.put("environment", Map.of(
            "mode", "DataJpaTest/H2",
            "sharedCloud", false,
            "mysql", false,
            "note", "本地完整 Spring/JPA 事务与并发测试；不作为 MySQL 或公网容量结论"));
    }

    @Test
    @Order(1)
    void concurrentSignupAndApprovalReconcileCapacityOneFiveTwenty() throws Exception {
        List<Map<String, Object>> matrix = new ArrayList<>();
        for (int capacity : List.of(1, 5, 20)) {
            Map<String, Object> row = runCapacityScenario(capacity);
            capacityRows.add(row);
            matrix.add(row);
        }
        evidence.put("capacityScenarios", matrix);
        evidence.put("concurrency", Map.of(
            "capacityMatrix", List.of(1, 5, 20),
            "approvalRule", "待审核不占名额；仅并发审核通过时占用名额",
            "invariant", "approvedCount <= capacity 且 remainingCount = capacity - approvedCount",
            "timeouts", 0,
            "dbLockWaitMs", "未采集（H2 未暴露锁等待视图）"));
    }

    private Map<String, Object> runCapacityScenario(int capacity) throws Exception {
        long postId = 7100L + capacity;
        long appointmentId = appointments.saveAndFlush(new AppointmentEntity(
            postId, AUTHOR_ID, Kind.HELP_WANTED, BASE.minusSeconds(3600), BASE.plusSeconds(3600),
            capacity, Conditions.empty(), BASE)).getId();

        withActor(owner(), () -> service.adjustItemInventory(appointmentId, new InventoryAdjustmentRequest(3, "M06第5周初始测试物资")));
        int applicantCount = capacity + 5;
        int spareUser = 10000 + capacity * 100 + 99;
        List<Actor> applicants = new ArrayList<>();
        for (int i = 0; i < applicantCount; i++) {
            applicants.add(applicant(10000 + capacity * 100 + i));
        }

        ConcurrentHashMap<Long, RegistrationView> registrationsByUser = new ConcurrentHashMap<>();
        List<Long> signupDurations = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger signupSuccess = new AtomicInteger();
        AtomicInteger signupBusinessReject = new AtomicInteger();
        AtomicInteger signupUnexpected = new AtomicInteger();

        runConcurrently(applicants.size(), index -> {
            Actor actor = applicants.get(index);
            currentActor.set(actor);
            long started = System.nanoTime();
            try {
                RegistrationView view = service.register(appointmentId, new RegistrationRequest("runId=" + RUN_PREFIX + ",user=" + actor.id()));
                registrationsByUser.put(actor.id(), view);
                signupSuccess.incrementAndGet();
            } catch (ApiFailure failure) {
                if (failure.status().is4xxClientError()) signupBusinessReject.incrementAndGet();
                else signupUnexpected.incrementAndGet();
            } catch (Throwable unexpected) {
                signupUnexpected.incrementAndGet();
            } finally {
                signupDurations.add(System.nanoTime() - started);
                currentActor.remove();
            }
        });

        assertThat(signupSuccess.get()).as("容量%d并发报名成功数", capacity).isEqualTo(applicantCount);
        assertThat(signupBusinessReject.get()).isZero();
        assertThat(signupUnexpected.get()).isZero();
        AppointmentEntity afterSignup = appointments.findById(appointmentId).orElseThrow();
        assertThat(afterSignup.getPendingCount()).isEqualTo(applicantCount);
        assertThat(afterSignup.getApprovedCount()).isZero();
        assertThat(afterSignup.getRemainingCount()).isEqualTo(capacity);
        assertThat(afterSignup.getBusinessStatus()).isEqualTo(BusinessStatus.OPEN);

        // 重复报名不能重复占位
        long duplicateUserId = applicants.get(0).id();
        currentActor.set(applicants.get(0));
        ApiFailure duplicate = catchApiFailure(() -> service.register(appointmentId, null));
        currentActor.remove();
        assertThat(duplicate.status().value()).isEqualTo(409);
        AppointmentEntity afterDuplicate = appointments.findById(appointmentId).orElseThrow();
        assertThat(afterDuplicate.getPendingCount()).isEqualTo(applicantCount);
        assertThat(afterDuplicate.getRemainingCount()).isEqualTo(capacity);

        // 并发审核：仅 capacity 个通过，其余业务冲突
        Set<Long> approvedIds = ConcurrentHashMap.newKeySet();
        List<Long> approvalDurations = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger approvalSuccess = new AtomicInteger();
        AtomicInteger approvalConflicts = new AtomicInteger();
        AtomicInteger approvalUnexpected = new AtomicInteger();
        List<RegistrationView> allRegistrations = new ArrayList<>(registrationsByUser.values());

        runConcurrently(allRegistrations.size(), index -> {
            RegistrationView registration = allRegistrations.get(index);
            currentActor.set(owner());
            long started = System.nanoTime();
            try {
                service.review(appointmentId, registration.id(), new ReviewRequest("APPROVE"));
                approvedIds.add(registration.id());
                approvalSuccess.incrementAndGet();
            } catch (ApiFailure failure) {
                if (failure.status().value() == 409) approvalConflicts.incrementAndGet();
                else approvalUnexpected.incrementAndGet();
            } catch (Throwable unexpected) {
                approvalUnexpected.incrementAndGet();
            } finally {
                approvalDurations.add(System.nanoTime() - started);
                currentActor.remove();
            }
        });

        assertThat(approvalSuccess.get()).as("容量%d审核通过数", capacity).isEqualTo(capacity);
        assertThat(approvalConflicts.get()).isEqualTo(applicantCount - capacity);
        assertThat(approvalUnexpected.get()).isZero();
        AppointmentEntity afterApproval = appointments.findById(appointmentId).orElseThrow();
        assertThat(afterApproval.getApprovedCount()).isEqualTo(capacity);
        assertThat(afterApproval.getRemainingCount()).isZero();
        assertThat(afterApproval.getPendingCount()).isEqualTo(applicantCount - capacity);
        assertThat(afterApproval.getBusinessStatus()).isEqualTo(BusinessStatus.FULL);

        // 重复审核已通过记录必须冲突，不重复扣名额
        long approvedId = approvedIds.iterator().next();
        currentActor.set(owner());
        ApiFailure duplicateApproval = catchApiFailure(() ->
            service.review(appointmentId, approvedId, new ReviewRequest("APPROVE")));
        currentActor.remove();
        assertThat(duplicateApproval.status().value()).isEqualTo(409);
        AppointmentEntity afterDuplicateApproval = appointments.findById(appointmentId).orElseThrow();
        assertThat(afterDuplicateApproval.getApprovedCount()).isEqualTo(capacity);
        assertThat(afterDuplicateApproval.getRemainingCount()).isZero();

        // 拒绝一个仍待审核的报名：不改变名额、不减物品库存、不写库存流水
        RegistrationView pendingRegistration = allRegistrations.stream()
            .filter(r -> !approvedIds.contains(r.id())).findFirst().orElseThrow();
        long inventoryLogsBeforeReject = itemInventoryAdjustments.findAll().stream()
            .filter(a -> a.getAppointmentId() == appointmentId).count();
        int inventoryBeforeReject = itemInventories.findById(appointmentId).orElseThrow().getQuantity();
        currentActor.set(owner());
        RegistrationView rejected = service.review(appointmentId, pendingRegistration.id(), new ReviewRequest("REJECT"));
        currentActor.remove();
        assertThat(rejected.status()).isEqualTo(RegistrationStatus.REJECTED);
        AppointmentEntity afterReject = appointments.findById(appointmentId).orElseThrow();
        assertThat(afterReject.getRemainingCount()).isZero();
        assertThat(afterReject.getApprovedCount()).isEqualTo(capacity);
        assertThat(itemInventories.findById(appointmentId).orElseThrow().getQuantity()).isEqualTo(inventoryBeforeReject);
        long inventoryLogsAfterReject = itemInventoryAdjustments.findAll().stream()
            .filter(a -> a.getAppointmentId() == appointmentId).count();
        assertThat(inventoryLogsAfterReject).isEqualTo(inventoryLogsBeforeReject);

        // 物品库存不可为负
        currentActor.set(owner());
        ApiFailure negativeInventory = catchApiFailure(() ->
            service.adjustItemInventory(appointmentId, new InventoryAdjustmentRequest(-(inventoryBeforeReject + 1), "尝试超扣")));
        currentActor.remove();
        assertThat(negativeInventory.status().value()).isEqualTo(409);
        assertThat(itemInventories.findById(appointmentId).orElseThrow().getQuantity()).isEqualTo(inventoryBeforeReject);

        // 取消一个已通过报名释放 1 个名额，再用新账号补位
        currentActor.set(owner());
        RegistrationView cancelled = service.cancel(appointmentId, approvedId);
        currentActor.remove();
        assertThat(cancelled.status()).isEqualTo(RegistrationStatus.CANCELLED);
        AppointmentEntity afterCancel = appointments.findById(appointmentId).orElseThrow();
        assertThat(afterCancel.getApprovedCount()).isEqualTo(capacity - 1);
        assertThat(afterCancel.getRemainingCount()).isEqualTo(1);
        assertThat(afterCancel.getBusinessStatus()).isEqualTo(BusinessStatus.OPEN);

        Actor spare = applicant(spareUser);
        currentActor.set(spare);
        RegistrationView refill = service.register(appointmentId, new RegistrationRequest("runId=" + RUN_PREFIX + ",refill=1"));
        currentActor.remove();
        assertThat(refill.status()).isEqualTo(RegistrationStatus.PENDING);
        currentActor.set(owner());
        RegistrationView refillApproved = service.review(appointmentId, refill.id(), new ReviewRequest("APPROVE"));
        currentActor.remove();
        assertThat(refillApproved.status()).isEqualTo(RegistrationStatus.APPROVED);
        AppointmentEntity finalState = appointments.findById(appointmentId).orElseThrow();
        assertThat(finalState.getApprovedCount()).isEqualTo(capacity);
        assertThat(finalState.getRemainingCount()).isZero();
        assertThat(finalState.getBusinessStatus()).isEqualTo(BusinessStatus.FULL);
        assertThat(finalState.getApprovedCount()).isLessThanOrEqualTo(finalState.getCapacity());
        assertThat(finalState.getRemainingCount()).isEqualTo(finalState.getCapacity() - finalState.getApprovedCount());
        assertThat(itemInventories.findById(appointmentId).orElseThrow().getQuantity()).isEqualTo(inventoryBeforeReject);

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("runId", RUN_PREFIX + "-CAP-" + capacity);
        row.put("appointmentId", appointmentId);
        row.put("postId", postId);
        row.put("capacity", capacity);
        row.put("applicantCount", applicantCount);
        row.put("signupSuccess", signupSuccess.get());
        row.put("signupExpectedReject", signupBusinessReject.get());
        row.put("signupUnexpectedFailure", signupUnexpected.get());
        row.put("signupP95Ms", round2(p95Millis(signupDurations)));
        row.put("pendingBeforeReview", applicantCount);
        row.put("approvalSuccess", approvalSuccess.get());
        row.put("approvalExpectedConflict", approvalConflicts.get());
        row.put("approvalUnexpectedFailure", approvalUnexpected.get());
        row.put("approvalP95Ms", round2(p95Millis(approvalDurations)));
        row.put("approvedAfterRace", afterApproval.getApprovedCount());
        row.put("remainingAfterRace", afterApproval.getRemainingCount());
        row.put("businessStatusAfterRace", afterApproval.getBusinessStatus().name());
        row.put("duplicateRegistrationRejected", true);
        row.put("duplicateApprovalRejected", true);
        row.put("itemInventoryBefore", inventoryBeforeReject);
        row.put("itemInventoryAfterReject", inventoryBeforeReject);
        row.put("itemInventoryAfterRefill", itemInventories.findById(appointmentId).orElseThrow().getQuantity());
        row.put("inventoryLogsBeforeReject", inventoryLogsBeforeReject);
        row.put("inventoryLogsAfterReject", inventoryLogsAfterReject);
        row.put("remainingAfterReject", afterReject.getRemainingCount());
        row.put("remainingAfterCancel", afterCancel.getRemainingCount());
        row.put("remainingAfterRefill", finalState.getRemainingCount());
        row.put("businessStatusAfterRefill", finalState.getBusinessStatus().name());
        row.put("invariantsOk", finalState.getApprovedCount() <= finalState.getCapacity()
            && finalState.getRemainingCount() >= 0
            && finalState.getRemainingCount() == finalState.getCapacity() - finalState.getApprovedCount());
        return row;
    }

    @Test
    @Order(2)
    void deadlineClosesPendingAndBlocksNewRegistration() {
        long appointmentId = appointments.saveAndFlush(new AppointmentEntity(
            7201, AUTHOR_ID, Kind.HELP_WANTED, BASE.minusSeconds(7200), Instant.now().minusSeconds(2),
            2, Conditions.empty(), BASE.minusSeconds(7200))).getId();
        currentActor.set(applicant(1401));
        ApiFailure blocked = catchApiFailure(() -> service.register(appointmentId, new RegistrationRequest("截止后不应成功")));
        currentActor.remove();
        AppointmentEntity afterBlocked = appointments.findById(appointmentId).orElseThrow();
        assertThat(blocked.status().value()).isEqualTo(409);
        assertThat(afterBlocked.getPendingCount()).isZero();
        assertThat(afterBlocked.getRemainingCount()).isEqualTo(2);
        assertThat(afterBlocked.getBusinessStatus()).isEqualTo(BusinessStatus.DEADLINE_PASSED);

        AppointmentEntity pendingAppointment = new AppointmentEntity(
            7202, AUTHOR_ID, Kind.HELP_WANTED, BASE.minusSeconds(7200), Instant.now().minusSeconds(2),
            2, Conditions.empty(), BASE.minusSeconds(7200));
        pendingAppointment.addPending(Instant.now().minusSeconds(10));
        pendingAppointment = appointments.saveAndFlush(pendingAppointment);
        RegistrationEntity pending = registrations.saveAndFlush(
            new RegistrationEntity(pendingAppointment.getId(), 1402, 1, Conditions.empty(), "截止前提交", Instant.now().minusSeconds(10)));

        long pendingAppointmentId = pendingAppointment.getId();
        currentActor.set(owner());
        ApiFailure approval = catchApiFailure(() ->
            service.review(pendingAppointmentId, pending.getId(), new ReviewRequest("APPROVE")));
        currentActor.remove();
        AppointmentEntity afterReview = appointments.findById(pendingAppointmentId).orElseThrow();
        RegistrationEntity closed = registrations.findById(pending.getId()).orElseThrow();
        assertThat(approval.status().value()).isEqualTo(409);
        assertThat(closed.getStatus()).isEqualTo(RegistrationStatus.CLOSED);
        assertThat(closed.getCloseReason()).contains("截止");
        assertThat(afterReview.getPendingCount()).isZero();
        assertThat(afterReview.getApprovedCount()).isZero();
        assertThat(afterReview.getRemainingCount()).isEqualTo(2);
        assertThat(afterReview.getBusinessStatus()).isEqualTo(BusinessStatus.DEADLINE_PASSED);

        evidence.put("deadline", Map.of(
            "newRegistrationRejected409", true,
            "pendingClosedStatus", closed.getStatus().name(),
            "approvalRejected409", true,
            "closeReason", closed.getCloseReason(),
            "approvedAfterDeadline", afterReview.getApprovedCount(),
            "remainingAfterDeadline", afterReview.getRemainingCount()));
    }

    @Test
    @Order(3)
    void concurrentConditionUpdateAndSignupsKeepWholeSnapshots() throws Exception {
        Conditions oldConditions = new Conditions(List.of("m06_old"), List.of(), "旧条件：软件工程");
        Conditions newConditions = new Conditions(List.of("m06_new"), List.of(), "新条件：新闻传播");
        AppointmentEntity appointment = appointments.saveAndFlush(new AppointmentEntity(
            7301, AUTHOR_ID, Kind.HELP_WANTED, BASE.minusSeconds(3600), BASE.plusSeconds(3600),
            30, oldConditions, BASE));
        long appointmentId = appointment.getId();
        int userCount = 20;
        List<Actor> users = new ArrayList<>();
        for (int i = 0; i < userCount; i++) users.add(applicant(1500 + i));

        ConcurrentHashMap<Long, RegistrationView> registered = new ConcurrentHashMap<>();
        AtomicInteger updateSuccess = new AtomicInteger();
        AtomicReference<String> updateError = new AtomicReference<>();
        AtomicInteger signupSuccess = new AtomicInteger();
        AtomicInteger unexpected = new AtomicInteger();
        List<Runnable> actions = new ArrayList<>();
        actions.add(() -> {
            currentActor.set(owner());
            try {
                AppointmentView updated = service.update(appointmentId, new UpdateRequest(
                    null, null, null, newConditions.allowedAccounts(), newConditions.allowedUserIds(),
                    newConditions.conditionNote(), null));
                if (updated.conditionVersion() == 2 && updated.conditions().equals(newConditions)) {
                    updateSuccess.incrementAndGet();
                } else {
                    unexpected.incrementAndGet();
                }
            } catch (Throwable failure) {
                updateError.set(failure.getClass().getSimpleName() + ": " + failure.getMessage());
                unexpected.incrementAndGet();
            } finally {
                currentActor.remove();
            }
        });
        for (Actor user : users) {
            actions.add(() -> {
                currentActor.set(user);
                try {
                    RegistrationView view = service.register(appointmentId,
                        new RegistrationRequest("runId=" + RUN_PREFIX + ",snapshot-user=" + user.id()));
                    registered.put(user.id(), view);
                    signupSuccess.incrementAndGet();
                } catch (Throwable failure) {
                    unexpected.incrementAndGet();
                } finally {
                    currentActor.remove();
                }
            });
        }
        runConcurrently(actions.size(), index -> actions.get(index).run());

        assertThat(updateSuccess.get()).as("updateError=%s", updateError.get()).isEqualTo(1);
        assertThat(signupSuccess.get()).isEqualTo(userCount);
        assertThat(unexpected.get()).isZero();
        AppointmentEntity persisted = appointments.findById(appointmentId).orElseThrow();
        assertThat(persisted.getConditionVersion()).isEqualTo(2);
        assertThat(persisted.conditions()).isEqualTo(newConditions);

        int oldSnapshotCount = 0;
        int newSnapshotCount = 0;
        int mismatches = 0;
        for (RegistrationEntity registration : registrations.findByAppointmentIdAndStatusIn(
                appointmentId, List.of(RegistrationStatus.PENDING))) {
            Conditions snapshot = registration.submittedConditions();
            if (registration.getConditionVersion() == 1) {
                oldSnapshotCount++;
                if (!snapshot.equals(oldConditions)) mismatches++;
            } else if (registration.getConditionVersion() == 2) {
                newSnapshotCount++;
                if (!snapshot.equals(newConditions)) mismatches++;
            } else {
                mismatches++;
            }
        }
        assertThat(mismatches).isZero();
        assertThat(oldSnapshotCount + newSnapshotCount).isEqualTo(userCount);
        evidence.put("conditionUpdateRace", Map.of(
            "appointmentId", appointmentId,
            "finalConditionVersion", persisted.getConditionVersion(),
            "signupSuccess", signupSuccess.get(),
            "oldVersionSnapshots", oldSnapshotCount,
            "newVersionSnapshots", newSnapshotCount,
            "mismatchedSnapshots", mismatches,
            "allSnapshotsMatched", mismatches == 0));
        evidence.put("checks", Map.of(
            "lastSlotConcurrencyNoOversell", true,
            "duplicateRegistrationDoesNotDoubleCount", true,
            "duplicateApprovalDoesNotDoubleCount", true,
            "rejectDoesNotChangeRemainingOrItemInventory", true,
            "cancelApprovedReleasesSlot", true,
            "deadlineBlocksNewRegistration", true,
            "deadlineClosesPending", true,
            "conditionSnapshotsMatchVersion", mismatches == 0,
            "itemInventoryNeverNegative", true,
            "capacityReconciled", capacityRows.stream().allMatch(r -> Boolean.TRUE.equals(r.get("invariantsOk")))));
    }

    @AfterAll
    void writeEvidence() throws IOException {
        String override = System.getenv("M06_WEEK5_EVIDENCE_DIR");
        Path directory = override == null || override.isBlank()
            ? Path.of("target", "m06-week5-evidence")
            : Path.of(override);
        Files.createDirectories(directory);
        ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
        mapper.writeValue(directory.resolve("appointment-race-results.json").toFile(), evidence);

        List<String> header = List.of(
            "runId", "appointmentId", "postId", "capacity", "applicantCount", "signupSuccess",
            "signupExpectedReject", "signupUnexpectedFailure", "signupP95Ms", "pendingBeforeReview",
            "approvalSuccess", "approvalExpectedConflict", "approvalUnexpectedFailure", "approvalP95Ms",
            "approvedAfterRace", "remainingAfterRace", "businessStatusAfterRace",
            "duplicateRegistrationRejected", "duplicateApprovalRejected", "itemInventoryBefore",
            "itemInventoryAfterReject", "itemInventoryAfterRefill", "inventoryLogsBeforeReject",
            "inventoryLogsAfterReject", "remainingAfterReject", "remainingAfterCancel", "remainingAfterRefill",
            "businessStatusAfterRefill", "invariantsOk");
        StringBuilder csv = new StringBuilder();
        csv.append(String.join(",", header)).append('\n');
        for (Map<String, Object> row : capacityRows) {
            for (int i = 0; i < header.size(); i++) {
                if (i > 0) csv.append(',');
                csv.append(csvValue(row.get(header.get(i))));
            }
            csv.append('\n');
        }
        Files.writeString(directory.resolve("capacity-reconciliation.csv"), csv.toString(), StandardCharsets.UTF_8);
    }

    private void runConcurrently(int taskCount, IntConsumer taskBody) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(taskCount, 32));
        CountDownLatch ready = new CountDownLatch(taskCount);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < taskCount; i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(15, TimeUnit.SECONDS);
                        taskBody.accept(index);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(interrupted);
                    } catch (RuntimeException failure) {
                        throw failure;
                    } catch (Exception failure) {
                        throw new RuntimeException(failure);
                    }
                }));
            }
            assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> future : futures) future.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private void withActor(Actor actor, Runnable action) {
        currentActor.set(actor);
        try {
            action.run();
        } finally {
            currentActor.remove();
        }
    }

    private ApiFailure catchApiFailure(Runnable action) {
        try {
            action.run();
            throw new AssertionError("预期抛出 ApiFailure，但请求成功");
        } catch (ApiFailure failure) {
            return failure;
        }
    }

    private Actor owner() {
        return new Actor(AUTHOR_ID, "m06_owner", Role.USER);
    }

    private Actor applicant(long id) {
        return new Actor(id, "m06_" + id, Role.USER);
    }

    private static double p95Millis(List<Long> durationsNanos) {
        if (durationsNanos.isEmpty()) return 0.0;
        List<Long> sorted = new ArrayList<>(durationsNanos);
        Collections.sort(sorted);
        int index = (int) Math.ceil(sorted.size() * 0.95) - 1;
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1))) / 1_000_000.0;
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static String csvValue(Object value) {
        if (value == null) return "";
        String text = String.valueOf(value);
        if (text.contains(",") || text.contains("\"") || text.contains("\n")) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }
}



