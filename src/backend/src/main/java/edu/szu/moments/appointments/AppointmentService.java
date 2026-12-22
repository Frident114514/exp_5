package edu.szu.moments.appointments;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;

import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.api.PageData;
import edu.szu.moments.appointments.AppointmentModels.*;
import edu.szu.moments.posts.PostAccess;
import edu.szu.moments.posts.NotificationPort;
import edu.szu.moments.posts.PostFailure;
import edu.szu.moments.posts.PostModels.PostState;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AppointmentService {
    public static final String SLOT_POLICY_NOTICE = "审核通过后才占名额";
    private static final String DEADLINE_CLOSE_REASON = "报名已截止，待审核申请已关闭";

    private final AppointmentRepository appointments;
    private final RegistrationRepository registrations;
    private final InventoryAdjustmentRepository adjustments;
    private final ItemInventoryRepository itemInventories;
    private final ItemInventoryAdjustmentRepository itemInventoryAdjustments;
    private final PostAccess postAccess;
    private final ApplicantProfileReader profiles;
    private final AppointmentActorProvider actors;
    private final AppointmentLockRegistry locks;
    private final Clock clock;
    /** M07 互助模块提供；独立装配时为 null，到位人数按 0 计算。 */
    private ArrivalRegistry arrivals;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private NotificationPort notifications;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setArrivalRegistry(ArrivalRegistry arrivals) {
        this.arrivals = arrivals;
    }

    public AppointmentService(AppointmentRepository appointments,
                              RegistrationRepository registrations,
                              InventoryAdjustmentRepository adjustments,
                              ItemInventoryRepository itemInventories,
                              ItemInventoryAdjustmentRepository itemInventoryAdjustments,
                              PostAccess postAccess,
                              ApplicantProfileReader profiles,
                              AppointmentActorProvider actors,
                              AppointmentLockRegistry locks,
                              @Qualifier("appointmentClock") Clock clock) {
        this.appointments = appointments;
        this.registrations = registrations;
        this.adjustments = adjustments;
        this.itemInventories = itemInventories;
        this.itemInventoryAdjustments = itemInventoryAdjustments;
        this.postAccess = postAccess;
        this.profiles = profiles;
        this.actors = actors;
        this.locks = locks;
        this.clock = clock;
    }

    @Transactional
    public AppointmentView create(CreateRequest request) {
        Actor actor = actors.requireUser();
        validateCreate(request);
        PostState post = postAccess.requireActiveForAppointment(request.postId());
        if (post.authorId() != actor.id()) throw forbidden("只能为本人动态创建预约");
        var snapshot = postAccess.snapshot(request.postId());
        if (snapshot.kind() != edu.szu.moments.posts.PostEntity.Kind.NORMAL
                && !snapshot.kind().name().equals(request.kind().name())) {
            throw conflict("动态分类与预约类型不一致");
        }
        if (appointments.existsByPostId(request.postId())) throw conflict("该动态已创建预约");
        Instant now = clock.instant();
        if (snapshot.kind() == edu.szu.moments.posts.PostEntity.Kind.NORMAL && request.publishAt().isAfter(now)) {
            throw conflict("定时预约须使用同类型动态，避免正文在开放前公开");
        }
        Conditions conditions = normalizeConditions(request.allowedAccounts(), request.allowedUserIds(), request.conditionNote());
        AppointmentEntity appointment = new AppointmentEntity(request.postId(), actor.id(), request.kind(),
            request.publishAt(), request.deadline(), request.capacity(), conditions, now);
        appointment.refreshStatus(now);
        try {
            return view(appointments.saveAndFlush(appointment));
        } catch (DataIntegrityViolationException duplicate) {
            throw conflict("该动态已创建预约");
        }
    }

    @Transactional
    public PageData<AppointmentView> listPublic(int page, int pageSize) {
        Instant now = clock.instant();
        Page<AppointmentEntity> result = appointments.findPublic(now, page(page, pageSize));
        result.forEach(a -> {
            a.refreshStatus(now);
            closePendingIfNeeded(a, now, DEADLINE_CLOSE_REASON);
        });
        Map<Long, Integer> arrived = arrivedCounts(result.getContent());
        Map<Long, Integer> inventory = itemInventoryCounts(result.getContent());
        return new PageData<>(result.getContent().stream()
            .map(a -> view(a, arrived.getOrDefault(a.getId(), 0), inventory.getOrDefault(a.getId(), 0))).toList(),
            result.getNumber() + 1, result.getSize(), result.getTotalElements());
    }

    @Transactional
    public PageData<AppointmentView> listMine(int page, int pageSize) {
        Actor actor = actors.requireUser();
        Instant now = clock.instant();
        Page<AppointmentEntity> result = appointments.findMine(actor.id(), page(page, pageSize));
        Map<Long, String> previews = postPreviews(result.getContent());
        result.forEach(a -> {
            a.refreshStatus(now);
            closePendingIfNeeded(a, now, DEADLINE_CLOSE_REASON);
        });
        Map<Long, Integer> arrived = arrivedCounts(result.getContent());
        Map<Long, Integer> inventory = itemInventoryCounts(result.getContent());
        return new PageData<>(result.getContent().stream()
            .map(a -> view(a, arrived.getOrDefault(a.getId(), 0), inventory.getOrDefault(a.getId(), 0),
                previews.get(a.getPostId()))).toList(),
            result.getNumber() + 1, result.getSize(), result.getTotalElements());
    }

    private Map<Long, String> postPreviews(List<AppointmentEntity> rows) {
        if (rows.isEmpty()) return Map.of();
        return appointments.previews(rows.stream().map(AppointmentEntity::getPostId).toList()).stream()
            .collect(java.util.stream.Collectors.toMap(AppointmentRepository.PostPreview::getPostId,
                AppointmentRepository.PostPreview::getPostText));
    }

    @Transactional
    public PageData<AppointmentParticipationView> listMyRegistrations(int page, int pageSize) {
        Actor actor = actors.requireUser();
        Instant now = clock.instant();
        Page<RegistrationEntity> result = registrations.findByApplicantIdOrderByUpdatedAtDescIdDesc(
            actor.id(), page(page, pageSize));
        List<AppointmentEntity> rows = appointments.findAllById(
            result.getContent().stream().map(RegistrationEntity::getAppointmentId).toList());
        Map<Long, AppointmentEntity> appointmentMap = new HashMap<>();
        for (AppointmentEntity a : rows) {
            a.refreshStatus(now);
            if (a.getPendingCount() > 0) closePendingIfNeeded(a, now, DEADLINE_CLOSE_REASON);
            if (a.getVisibilityStatus() == VisibilityStatus.PUBLIC) appointmentMap.put(a.getId(), a);
        }
        Map<Long, String> previews = postPreviews(List.copyOf(appointmentMap.values()));
        Map<Long, Integer> arrived = arrivedCounts(rows);
        Map<Long, Integer> inventory = itemInventoryCounts(rows);
        List<AppointmentParticipationView> items = new ArrayList<>();
        for (RegistrationEntity registration : result.getContent()) {
            AppointmentEntity appointment = appointmentMap.get(registration.getAppointmentId());
            String postText = appointment == null ? null : previews.get(appointment.getPostId());
            AppointmentView visible = postText == null ? null : view(appointment,
                arrived.getOrDefault(appointment.getId(), 0), inventory.getOrDefault(appointment.getId(), 0));
            items.add(new AppointmentParticipationView(visible, registrationView(registration), postText));
        }
        return new PageData<>(items, result.getNumber() + 1, result.getSize(), result.getTotalElements());
    }

    @Transactional
    public AppointmentView detail(long id) {
        AppointmentEntity appointment = find(id);
        Instant now = clock.instant();
        appointment.refreshStatus(now);
        closePendingIfNeeded(appointment, now, DEADLINE_CLOSE_REASON);
        try {
            postAccess.requireActiveForAppointment(appointment.getPostId());
        } catch (PostFailure invisible) {
            // 预约模块没有 posts 的局部异常映射，且 detail 自身在事务内；这里统一转成既有 404。
            throw notFound("预约不存在或尚未公开");
        }
        Actor actor = actors.optionalUser();
        boolean owner = actor != null && actor.id() == appointment.getAuthorId();
        if (appointment.getVisibilityStatus() != VisibilityStatus.PUBLIC && !owner) throw notFound("预约不存在或尚未公开");
        if (owner) {
            return view(appointment, postPreviews(List.of(appointment)).get(appointment.getPostId()));
        }
        return view(appointment);
    }

    @Transactional
    public AppointmentView update(long id, UpdateRequest request) {
        if (request == null) throw validation("修改内容不能为空");
        ReentrantLock lock = locks.lock(id);
        lock.lock();
        try {
            AppointmentEntity appointment = lockAppointment(id);
            Actor actor = actors.requireUser();
            requireOwner(actor, appointment);
            Instant now = clock.instant();
            Instant publishAt = request.publishAt() != null ? request.publishAt() : appointment.getPublishAt();
            Instant deadline = request.deadline() != null ? request.deadline() : appointment.getDeadline();
            if (!deadline.isAfter(publishAt)) throw validation("截止时间必须晚于发布时间");
            Conditions current = appointment.conditions();
            Conditions next = normalizeConditions(
                request.allowedAccounts() != null ? request.allowedAccounts() : current.allowedAccounts(),
                request.allowedUserIds() != null ? request.allowedUserIds() : current.allowedUserIds(),
                request.conditionNote() != null ? request.conditionNote() : current.conditionNote());

            int oldRemaining = appointment.getRemainingCount();
            int nextCapacity = request.capacity() != null ? request.capacity() : appointment.getCapacity();
            if (nextCapacity < 1) throw validation("人数上限必须大于 0");
            int nextRemaining = nextCapacity - appointment.getApprovedCount();
            if (nextRemaining < 0) throw conflict("新人数上限小于已通过人数");

            appointment.updateWindow(publishAt, deadline, now);
            appointment.updateCapacity(nextCapacity, nextRemaining, now);
            appointment.setConditions(next, now);
            if (request.hidden() != null) appointment.setHidden(request.hidden(), now);
            appointment.refreshStatus(now);
            closePendingIfNeeded(appointment, now, DEADLINE_CLOSE_REASON);
            if (oldRemaining != nextRemaining) {
                addInventoryLog(appointment, oldRemaining, nextRemaining, "修改预约名额上限", InventorySource.MANUAL_ADJUSTMENT,
                    null, actor.id(), now);
            }
            appointments.save(appointment);
            return view(appointment);
        } finally {
            locks.unlock(id, lock);
        }
    }

    @Transactional
    public AppointmentView setStatus(long id, StatusRequest request) {
        ReentrantLock lock = locks.lock(id);
        lock.lock();
        try {
            AppointmentEntity appointment = lockAppointment(id);
            Actor actor = actors.requireUser();
            requireOwner(actor, appointment);
            if (request == null || request.status() == null
                    || request.status() == BusinessStatus.FULL
                    || request.status() == BusinessStatus.DEADLINE_PASSED) {
                throw validation("业务状态只能设置为 OPEN、CLOSED 或 RESOLVED");
            }
            if (appointment.isTerminal()) {
                throw conflict("已关闭或已解决的预约为终态，不能重新打开");
            }
            Instant now = clock.instant();
            appointment.setManualBusinessStatus(request.status(), now);
            if (request.status() == BusinessStatus.CLOSED || request.status() == BusinessStatus.RESOLVED) {
                String reason = request.status() == BusinessStatus.RESOLVED
                    ? "预约已解决，待审核申请已关闭" : "预约已关闭，待审核申请已关闭";
                closePending(appointment, reason, now);
            }
            appointment.refreshStatus(now);
            closePendingIfNeeded(appointment, now, DEADLINE_CLOSE_REASON);
            appointments.save(appointment);
            return view(appointment);
        } finally {
            locks.unlock(id, lock);
        }
    }

    @Transactional(noRollbackFor = ApiFailure.class)
    public RegistrationView register(long appointmentId) {
        return register(appointmentId, null);
    }

    @Transactional(noRollbackFor = ApiFailure.class)
    public RegistrationView register(long appointmentId, RegistrationRequest request) {
        String applicantNote = normalizeApplicantNote(request == null ? null : request.applicantNote());
        ReentrantLock lock = locks.lock(appointmentId);
        lock.lock();
        try {
            AppointmentEntity appointment = lockAppointment(appointmentId);
            Instant now = clock.instant();
            appointment.refreshStatus(now);
            closePendingIfNeeded(appointment, now, DEADLINE_CLOSE_REASON);
            if (appointment.getKind() == Kind.HELP_WANTED && !now.isBefore(appointment.getDeadline())) {
                appointments.save(appointment);
                throw conflict("预约已截止");
            }
            Actor actor = actors.requireUser();
            if (actor.id() == appointment.getAuthorId()) throw forbidden("预约作者不能报名自己的预约");
            postAccess.requireVisible(appointment.getPostId());
            if (appointment.getVisibilityStatus() != VisibilityStatus.PUBLIC) throw notFound("预约尚未公开");
            if (appointment.getBusinessStatus() == BusinessStatus.CLOSED
                    || appointment.getBusinessStatus() == BusinessStatus.RESOLVED) throw conflict("预约已关闭或已解决");
            if (appointment.getApprovedCount() >= appointment.getCapacity() || appointment.getRemainingCount() <= 0) {
                appointment.refreshStatus(now);
                throw conflict("预约已满员");
            }
            profiles.find(actor.id()).filter(p -> "ACTIVE".equals(p.status()))
                .orElseThrow(() -> new ApiFailure(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "账号不可用"));

            Optional<RegistrationEntity> existing = registrations.findByAppointmentIdAndApplicantId(appointmentId, actor.id());
            RegistrationEntity registration;
            if (existing.isPresent()) {
                registration = existing.get();
                if (registration.getStatus() == RegistrationStatus.PENDING) throw conflict("报名正在审核中");
                if (registration.getStatus() == RegistrationStatus.APPROVED) throw conflict("已经通过报名");
                registration.reregister(appointment.getConditionVersion(), appointment.conditions(), applicantNote, now);
            } else {
                registration = new RegistrationEntity(appointmentId, actor.id(), appointment.getConditionVersion(),
                    appointment.conditions(), applicantNote, now);
            }

            appointment.addPending(now);
            registration = registrations.saveAndFlush(registration);
            appointments.save(appointment);
            if (notifications != null) {
                notifications.recordRegistration(appointment.getAuthorId(), actor.id(), appointment.getPostId(),
                    registration.getId(), registration.getStatus().name());
            }
            return registrationView(registration);
        } finally {
            locks.unlock(appointmentId, lock);
        }
    }

    @Transactional(noRollbackFor = ApiFailure.class)
    public RegistrationView review(long appointmentId, long registrationId, ReviewRequest request) {
        ReentrantLock lock = locks.lock(appointmentId);
        lock.lock();
        try {
            AppointmentEntity appointment = lockAppointment(appointmentId);
            Actor actor = actors.requireUser();
            requireOwner(actor, appointment);
            if (request == null || request.action() == null) throw validation("审核动作必须为 APPROVE 或 REJECT");
            String action = request.action().trim().toUpperCase(Locale.ROOT);
            if (!"APPROVE".equals(action) && !"REJECT".equals(action)) {
                throw validation("审核动作必须为 APPROVE 或 REJECT");
            }
            Instant now = clock.instant();
            appointment.refreshStatus(now);
            closePendingIfNeeded(appointment, now, DEADLINE_CLOSE_REASON);
            RegistrationEntity registration = registrations.lockByIdAndAppointmentId(registrationId, appointmentId)
                .orElseThrow(() -> notFound("报名记录不存在"));
            if (registration.getStatus() == RegistrationStatus.CLOSED) {
                appointments.save(appointment);
                throw conflict(registration.getCloseReason() == null ? "报名申请已关闭" : registration.getCloseReason());
            }
            if (registration.getStatus() != RegistrationStatus.PENDING) throw conflict("只有待审核报名可以审核");
            if ("APPROVE".equals(action)) {
                if (appointment.isTerminal()) {
                    appointments.save(appointment);
                    throw conflict("预约已关闭或已解决，不能继续审核");
                }
                if (appointment.getKind() == Kind.HELP_WANTED && !now.isBefore(appointment.getDeadline())) {
                    appointments.save(appointment);
                    throw conflict("报名已截止，不能通过审核");
                }
                if (appointment.getApprovedCount() >= appointment.getCapacity()
                        || appointment.getRemainingCount() <= 0) {
                    throw conflict("预约剩余名额不足");
                }
                int before = appointment.getRemainingCount();
                appointment.approvePending(now);
                registration.approve(now);
                addInventoryLog(appointment, before, appointment.getRemainingCount(), "审核通过占用名额",
                    InventorySource.REVIEW_APPROVE, registration.getId(), actor.id(), now);
            } else {
                appointment.rejectPending(now);
                registration.reject(now);
            }
            appointment.refreshStatus(now);
            appointments.save(appointment);
            registrations.save(registration);
            if (notifications != null) {
                notifications.recordRegistration(registration.getApplicantId(), actor.id(), appointment.getPostId(),
                    registration.getId(), registration.getStatus().name());
            }
            return registrationView(registration);
        } finally {
            locks.unlock(appointmentId, lock);
        }
    }

    @Transactional(noRollbackFor = ApiFailure.class)
    public RegistrationView cancel(long appointmentId, long registrationId) {
        ReentrantLock lock = locks.lock(appointmentId);
        lock.lock();
        try {
            AppointmentEntity appointment = lockAppointment(appointmentId);
            Actor actor = actors.requireUser();
            Instant now = clock.instant();
            appointment.refreshStatus(now);
            closePendingIfNeeded(appointment, now, DEADLINE_CLOSE_REASON);
            RegistrationEntity registration = registrations.lockByIdAndAppointmentId(registrationId, appointmentId)
                .orElseThrow(() -> notFound("报名记录不存在"));
            boolean owner = actor.id() == appointment.getAuthorId();
            boolean applicant = actor.id() == registration.getApplicantId();
            if (!owner && !applicant) throw forbidden("只能取消本人报名或管理本人预约");
            if (registration.getStatus() == RegistrationStatus.CANCELLED) return registrationView(registration);
            if (registration.getStatus() == RegistrationStatus.CLOSED) {
                appointments.save(appointment);
                throw conflict(registration.getCloseReason() == null ? "报名申请已关闭" : registration.getCloseReason());
            }
            if (registration.getStatus() == RegistrationStatus.REJECTED) throw conflict("已拒绝的报名不能取消");
            CancelSource source = owner ? CancelSource.AUTHOR : CancelSource.APPLICANT;
            if (registration.getStatus() == RegistrationStatus.PENDING) {
                appointment.cancelPending(now);
            } else if (registration.getStatus() == RegistrationStatus.APPROVED) {
                int before = appointment.getRemainingCount();
                appointment.cancelApproved(now);
                addInventoryLog(appointment, before, appointment.getRemainingCount(), "取消已通过报名释放名额",
                    InventorySource.CANCEL_APPROVED, registration.getId(), actor.id(), now);
            }
            registration.cancel(source, now);
            if (owner && notifications != null) {
                notifications.recordRegistration(registration.getApplicantId(), actor.id(), appointment.getPostId(),
                    registration.getId(), registration.getStatus().name());
            }
            appointment.refreshStatus(now);
            appointments.save(appointment);
            registrations.save(registration);
            return registrationView(registration);
        } finally {
            locks.unlock(appointmentId, lock);
        }
    }

    @Transactional
    public RegistrationView myRegistration(long appointmentId) {
        Actor actor = actors.requireUser();
        AppointmentEntity appointment = find(appointmentId);
        Instant now = clock.instant();
        appointment.refreshStatus(now);
        closePendingIfNeeded(appointment, now, DEADLINE_CLOSE_REASON);
        return registrations.findByAppointmentIdAndApplicantId(appointmentId, actor.id())
            .map(this::registrationView).orElseThrow(() -> notFound("尚未报名该预约"));
    }

    @Transactional
    public PageData<RegistrationView> listRegistrations(long appointmentId, RegistrationStatus status,
                                                        int page, int pageSize) {
        Actor actor = actors.requireUser();
        AppointmentEntity appointment = find(appointmentId);
        requireOwner(actor, appointment);
        Instant now = clock.instant();
        appointment.refreshStatus(now);
        closePendingIfNeeded(appointment, now, DEADLINE_CLOSE_REASON);
        Page<RegistrationEntity> result = status == null
            ? registrations.findByAppointmentIdOrderByCreatedAtDesc(appointmentId, page(page, pageSize))
            : registrations.findByAppointmentIdAndStatusOrderByCreatedAtDesc(appointmentId, status, page(page, pageSize));
        return new PageData<>(result.getContent().stream().map(this::registrationView).toList(),
            result.getNumber() + 1, result.getSize(), result.getTotalElements());
    }

    /** 名额容量调整；不等于物品库存调整。 */
    @Transactional
    public AppointmentView adjustInventory(long appointmentId, InventoryAdjustmentRequest request) {
        ReentrantLock lock = locks.lock(appointmentId);
        lock.lock();
        try {
            AppointmentEntity appointment = lockAppointment(appointmentId);
            Actor actor = actors.requireUser();
            requireOwner(actor, appointment);
            if (request == null || request.delta() == 0) throw validation("名额调整量不能为 0");
            String reason = normalizeReason(request.reason());
            Instant now = clock.instant();
            int before = appointment.getRemainingCount();
            int after = appointment.adjustCapacity(request.delta(), now);
            if (after < 0) throw conflict("调整会导致人数上限低于已通过人数或剩余名额为负");
            appointment.refreshStatus(now);
            addInventoryLog(appointment, before, after, reason, InventorySource.MANUAL_ADJUSTMENT,
                null, actor.id(), now);
            appointments.save(appointment);
            return view(appointment);
        } finally {
            locks.unlock(appointmentId, lock);
        }
    }

    @Transactional
    public PageData<InventoryAdjustmentView> listInventoryLogs(long appointmentId, int page, int pageSize) {
        Actor actor = actors.requireUser();
        AppointmentEntity appointment = find(appointmentId);
        requireOwner(actor, appointment);
        Page<InventoryAdjustmentEntity> result = adjustments.findByAppointmentIdOrderByCreatedAtDesc(appointmentId, page(page, pageSize));
        return new PageData<>(result.getContent().stream().map(i -> new InventoryAdjustmentView(
            i.getId(), i.getDelta(), i.getRemainingBefore(), i.getRemainingAfter(), i.getReason(),
            i.getSource(), i.getSourceId(), i.getOperatorId(), i.getCreatedAt())).toList(),
            result.getNumber() + 1, result.getSize(), result.getTotalElements());
    }

    /** 物品库存由作者更新，独立于 capacity / remainingCount 报名名额。 */
    @Transactional
    public ItemInventoryView adjustItemInventory(long appointmentId, InventoryAdjustmentRequest request) {
        ReentrantLock lock = locks.lock(appointmentId);
        lock.lock();
        try {
            AppointmentEntity appointment = lockAppointment(appointmentId);
            Actor actor = actors.requireUser();
            requireOwner(actor, appointment);
            if (request == null || request.delta() == 0) throw validation("物品库存调整量不能为 0");
            String reason = normalizeReason(request.reason());
            Instant now = clock.instant();
            ItemInventoryEntity inventory = itemInventories.findById(appointmentId)
                .orElseGet(() -> new ItemInventoryEntity(appointmentId, now));
            int before = inventory.getQuantity();
            if (before + request.delta() < 0) throw conflict("物品库存不能为负数");
            inventory.apply(request.delta(), now);
            itemInventories.save(inventory);
            itemInventoryAdjustments.save(new ItemInventoryAdjustmentEntity(
                appointmentId, before, inventory.getQuantity(), reason, actor.id(), now));
            return new ItemInventoryView(appointmentId, inventory.getQuantity(), inventory.getUpdatedAt());
        } finally {
            locks.unlock(appointmentId, lock);
        }
    }

    @Transactional
    public PageData<ItemInventoryAdjustmentView> listItemInventoryAdjustments(long appointmentId, int page, int pageSize) {
        Actor actor = actors.requireUser();
        AppointmentEntity appointment = find(appointmentId);
        requireOwner(actor, appointment);
        Page<ItemInventoryAdjustmentEntity> result = itemInventoryAdjustments
            .findByAppointmentIdOrderByCreatedAtDesc(appointmentId, page(page, pageSize));
        return new PageData<>(result.getContent().stream().map(i -> new ItemInventoryAdjustmentView(
            i.getId(), i.getAppointmentId(), i.getDelta(), i.getQuantityBefore(), i.getQuantityAfter(),
            i.getReason(), i.getOperatorId(), i.getCreatedAt())).toList(),
            result.getNumber() + 1, result.getSize(), result.getTotalElements());
    }

    /** 定时任务入口：按截止时间批量关闭缺人预约的待审核报名。 */
    @Transactional
    public int closeExpiredPendingApplications() {
        Instant now = clock.instant();
        List<Long> ids = registrations.findAppointmentIdsWithPendingPastDeadline(
            RegistrationStatus.PENDING, Kind.HELP_WANTED, now);
        if (ids == null || ids.isEmpty()) return 0;
        int closed = 0;
        for (Long appointmentId : ids) {
            ReentrantLock lock = locks.lock(appointmentId);
            lock.lock();
            try {
                AppointmentEntity appointment = lockAppointment(appointmentId);
                appointment.refreshStatus(now);
                closed += closePendingIfNeeded(appointment, now, DEADLINE_CLOSE_REASON);
                appointments.save(appointment);
            } finally {
                locks.unlock(appointmentId, lock);
            }
        }
        return closed;
    }

    /** 作者把已通过的报名者标记为已到位；重复标记幂等，不重复写记录。 */
    @Transactional
    public AttendanceView markArrived(long appointmentId, AttendanceMarkRequest request) {
        ReentrantLock lock = locks.lock(appointmentId);
        lock.lock();
        try {
            AppointmentEntity appointment = lockAppointment(appointmentId);
            Actor actor = actors.requireUser();
            requireOwner(actor, appointment);
            postAccess.requireVisible(appointment.getPostId());
            if (appointment.getKind() != Kind.HELP_WANTED) throw validation("只有缺人预约可以标记已到位");
            if (request == null || request.userId() == null || request.userId() < 1) {
                throw validation("报名用户 ID 必须大于 0");
            }
            if (appointment.isTerminal()) throw conflict("预约已关闭或已解决，不能标记到位");
            long userId = request.userId();
            RegistrationEntity registration = registrations
                .findByAppointmentIdAndApplicantId(appointmentId, userId)
                .orElseThrow(() -> notFound("该用户没有报名记录"));
            if (registration.getStatus() != RegistrationStatus.APPROVED) {
                throw conflict("只能标记审核通过的报名者");
            }
            ArrivalRegistry registry = arrivals;
            if (registry == null) {
                throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "到位服务暂不可用");
            }
            return registry.mark(appointmentId, appointment.getPostId(), userId, actor.id(), clock.instant()).view();
        } finally {
            locks.unlock(appointmentId, lock);
        }
    }

    /** 作者或管理员查看到位记录；管理员只读。 */
    @Transactional(readOnly = true)
    public PageData<AttendanceView> listAttendance(long appointmentId, int page, int pageSize) {
        Actor actor = actors.optionalUser();
        if (actor == null) throw new ApiFailure(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "请登录后查看");
        AppointmentEntity appointment = find(appointmentId);
        if (actor.role() != Role.ADMIN && actor.id() != appointment.getAuthorId()) {
            throw forbidden("只能查看本人预约的到位记录");
        }
        ArrivalRegistry registry = arrivals;
        if (registry == null) {
            throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "到位服务暂不可用");
        }
        page(page, pageSize);
        return registry.list(appointmentId, page, pageSize);
    }

    private int closePending(AppointmentEntity appointment, String reason, Instant now) {
        List<RegistrationEntity> pending = registrations.findByAppointmentIdAndStatusIn(
            appointment.getId(), List.of(RegistrationStatus.PENDING));
        if (pending == null || pending.isEmpty()) return 0;
        int closed = 0;
        for (RegistrationEntity registration : pending) {
            appointment.closePending(now);
            registration.close(reason, now);
            registrations.save(registration);
            if (notifications != null) {
                notifications.recordRegistration(registration.getApplicantId(), appointment.getAuthorId(),
                    appointment.getPostId(), registration.getId(), "CLOSED");
            }
            closed++;
        }
        return closed;
    }

    private int closePendingIfNeeded(AppointmentEntity appointment, Instant now, String reason) {
        if (appointment.getKind() != Kind.HELP_WANTED || now.isBefore(appointment.getDeadline())) return 0;
        return closePending(appointment, reason, now);
    }

    private AppointmentEntity find(long id) {
        return appointments.findById(id).orElseThrow(() -> notFound("预约不存在"));
    }

    private AppointmentEntity lockAppointment(long id) {
        return appointments.lockById(id).orElseThrow(() -> notFound("预约不存在"));
    }

    private void requireOwner(Actor actor, AppointmentEntity appointment) {
        if (actor.id() != appointment.getAuthorId()) throw forbidden("只能管理本人预约");
    }

    private void validateCreate(CreateRequest request) {
        if (request == null || request.kind() == null || request.publishAt() == null || request.deadline() == null) {
            throw validation("类型、发布时间和截止时间不能为空");
        }
        if (request.postId() < 1 || request.capacity() < 1) throw validation("动态 ID 和人数上限必须大于 0");
        if (!request.deadline().isAfter(request.publishAt())) throw validation("截止时间必须晚于发布时间");
    }

    private Conditions normalizeConditions(List<String> rawAccounts, List<Long> rawIds, String note) {
        if ((rawAccounts != null && rawAccounts.size() > 200) || (rawIds != null && rawIds.size() > 200)) {
            throw validation("账号或用户 ID 条件最多各 200 项");
        }
        List<String> accounts = rawAccounts == null ? List.of() : rawAccounts.stream()
            .filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty())
            .map(s -> s.toLowerCase(Locale.ROOT)).distinct().limit(200).toList();
        List<Long> ids = rawIds == null ? List.of() : rawIds.stream().filter(Objects::nonNull).distinct().limit(200).toList();
        if (accounts.stream().anyMatch(a -> a.length() > 32)) throw validation("账号条件最多 32 个字符");
        if (ids.stream().anyMatch(id -> id < 1)) throw validation("用户 ID 条件必须大于 0");
        String text = note == null ? null : note.trim();
        if (text != null && text.codePointCount(0, text.length()) > 500) throw validation("条件说明最多 500 个字符");
        return new Conditions(accounts, ids, text == null || text.isEmpty() ? null : text);
    }

    private String normalizeApplicantNote(String note) {
        if (note == null) return null;
        String value = note.trim();
        if (value.codePointCount(0, value.length()) > 1000) throw validation("申请资料最多 1000 个字符");
        return value.isEmpty() ? null : value;
    }

    private String normalizeReason(String raw) {
        String reason = raw == null ? "" : raw.trim();
        if (reason.isEmpty() || reason.codePointCount(0, reason.length()) > 200) {
            throw validation("调整原因长度须为 1–200 个字符");
        }
        return reason;
    }

    private void addInventoryLog(AppointmentEntity appointment, int before, int after, String reason,
                                 InventorySource source, Long sourceId, long operatorId, Instant now) {
        if (before == after) return;
        adjustments.save(new InventoryAdjustmentEntity(appointment.getId(), before, after, reason, source, sourceId, operatorId, now));
    }

    private Pageable page(int page, int pageSize) {
        if (page < 1 || pageSize < 1 || pageSize > 50) throw validation("页码从 1 开始，每页 1–50 条");
        return PageRequest.of(page - 1, pageSize);
    }

    private AppointmentView view(AppointmentEntity a) {
        return view(a, null);
    }

    private AppointmentView view(AppointmentEntity a, String postText) {
        int arrived = arrivals == null ? 0 : arrivals.arrivedCount(a.getId());
        int inventory = itemInventories.findById(a.getId()).map(ItemInventoryEntity::getQuantity).orElse(0);
        return view(a, arrived, inventory, postText);
    }

    private AppointmentView view(AppointmentEntity a, int arrivedCount, int itemInventory) {
        return view(a, arrivedCount, itemInventory, null);
    }

    private AppointmentView view(AppointmentEntity a, int arrivedCount, int itemInventory, String postText) {
        int registrationGap = Math.max(0, a.getCapacity() - a.getApprovedCount());
        int arrivalGap = Math.max(0, a.getCapacity() - arrivedCount);
        return new AppointmentView(a.getId(), a.getPostId(), a.getAuthorId(), a.getKind(), a.getPublishAt(),
            a.getDeadline(), a.getCapacity(), a.getApprovedCount(), a.getPendingCount(), a.getRemainingCount(),
            a.getVisibilityStatus(), a.getBusinessStatus(), a.conditions(), a.getCreatedAt(), a.getUpdatedAt(),
            arrivedCount, registrationGap, arrivalGap, gapStatus(a, arrivedCount), a.getConditionVersion(),
            itemInventory, false, SLOT_POLICY_NOTICE, SLOT_POLICY_NOTICE,
            AidStatusText.appointment(a.getKind(), a.getBusinessStatus(), a.getApprovedCount(),
                a.getCapacity(), a.getDeadline(), clock.instant()), postText);
    }

    private Map<Long, Integer> arrivedCounts(List<AppointmentEntity> rows) {
        if (arrivals == null || rows.isEmpty()) return Map.of();
        return arrivals.arrivedCounts(rows.stream().map(AppointmentEntity::getId).toList());
    }

    private Map<Long, Integer> itemInventoryCounts(List<AppointmentEntity> rows) {
        if (rows.isEmpty()) return Map.of();
        Map<Long, Integer> result = new HashMap<>();
        for (ItemInventoryEntity inventory : itemInventories.findByAppointmentIdIn(
                rows.stream().map(AppointmentEntity::getId).toList())) {
            result.put(inventory.getAppointmentId(), inventory.getQuantity());
        }
        return result;
    }

    /** 缺口状态以到位为准：COMPLETE（全到位）→ FILLED（报名满未全到）→ OPEN（还缺报名）。 */
    private GapStatus gapStatus(AppointmentEntity a, int arrived) {
        if (a.getBusinessStatus() == BusinessStatus.RESOLVED) return GapStatus.RESOLVED;
        if (a.getBusinessStatus() == BusinessStatus.CLOSED
                || a.getBusinessStatus() == BusinessStatus.DEADLINE_PASSED) return GapStatus.CLOSED;
        if (arrived >= a.getCapacity()) return GapStatus.COMPLETE;
        if (a.getApprovedCount() >= a.getCapacity()) return GapStatus.FILLED;
        return GapStatus.OPEN;
    }

    private RegistrationView registrationView(RegistrationEntity r) {
        return new RegistrationView(r.getId(), r.getAppointmentId(), r.getApplicantId(), r.getStatus(),
            r.getCancelSource(), r.getCreatedAt(), r.getReviewedAt(), r.getCancelledAt(), r.getUpdatedAt(),
            r.getConditionVersion(), r.submittedConditions(), r.getApplicantNote(), r.getCloseReason());
    }

    private static ApiFailure validation(String message) { return new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message); }
    private static ApiFailure forbidden(String message) { return new ApiFailure(HttpStatus.FORBIDDEN, "FORBIDDEN", message); }
    private static ApiFailure notFound(String message) { return new ApiFailure(HttpStatus.NOT_FOUND, "NOT_FOUND", message); }
    private static ApiFailure conflict(String message) { return new ApiFailure(HttpStatus.CONFLICT, "CONFLICT", message); }
}
