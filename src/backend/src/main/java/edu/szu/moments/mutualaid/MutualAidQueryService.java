package edu.szu.moments.mutualaid;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;

import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.api.PageData;
import edu.szu.moments.appointments.AidStatusText;
import edu.szu.moments.appointments.AppointmentEntity;
import edu.szu.moments.appointments.AppointmentModels.*;
import edu.szu.moments.appointments.AppointmentRepository;
import edu.szu.moments.appointments.AppointmentService;
import edu.szu.moments.auth.UserProfile;
import edu.szu.moments.mutualaid.MutualAidModels.*;
import edu.szu.moments.posts.PostAccess;
import edu.szu.moments.posts.PostEntity;
import edu.szu.moments.posts.PostFailure;
import edu.szu.moments.posts.PostFilter;
import edu.szu.moments.posts.PostStatus;
import edu.szu.moments.posts.PostModels.PostSnapshot;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 状态查询与失物状态机。
 * 缺人/失物的业务状态以 appointments.business_status 为唯一来源；求助以 help_requests 为准并镜像到 posts.aid_status。
 */
@Service
public class MutualAidQueryService {
    private final PostAccess postAccess;
    private final AppointmentRepository appointments;
    private final AppointmentService appointmentService;
    private final HelpRequestRepository helpRequests;
    private final OperationLogger logger;
    private final MutualAidActorProvider actors;
    private final JdbcTemplate jdbc;
    private final java.time.Clock clock;

    public MutualAidQueryService(PostAccess postAccess, AppointmentRepository appointments,
                                 AppointmentService appointmentService, HelpRequestRepository helpRequests,
                                 OperationLogger logger, MutualAidActorProvider actors, JdbcTemplate jdbc,
                                 @Qualifier("mutualAidClock") java.time.Clock clock) {
        this.postAccess = postAccess;
        this.appointments = appointments;
        this.appointmentService = appointmentService;
        this.helpRequests = helpRequests;
        this.logger = logger;
        this.actors = actors;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** 单条聚合状态：先走 M02 的 PostAccess，删除动态或禁用作者统一 404。 */
    @Transactional(readOnly = true)
    public MutualAidPostView view(long postId) {
        PostSnapshot post = postAccess.publicSnapshot(postId);
        return view(post, appointments.findByPostId(postId).orElse(null),
            helpRequests.findById(postId).orElse(null), actors.optionalUser());
    }

    /** 批量查询：不可见的动态直接省略而不是整批失败，保证 M05 列表可用。 */
    @Transactional(readOnly = true)
    public List<MutualAidPostView> batch(List<Long> postIds) {
        List<Long> ids = normalizeIds(postIds);
        Map<Long, AppointmentEntity> appointmentMap = new HashMap<>();
        appointments.findByPostIdIn(ids).forEach(a -> appointmentMap.put(a.getPostId(), a));
        Map<Long, HelpRequestEntity> helpMap = new HashMap<>();
        helpRequests.findByPostIdIn(ids).forEach(h -> helpMap.put(h.getPostId(), h));
        UserProfile viewer = actors.optionalUser();
        List<MutualAidPostView> result = new ArrayList<>();
        for (long id : ids) {
            try {
                result.add(view(postAccess.publicSnapshot(id), appointmentMap.get(id), helpMap.get(id), viewer));
            } catch (PostFailure invisible) {
                // 删除、隐藏或作者被禁用的动态不返回，语义与单条 404 一致
            }
        }
        return result;
    }

    /** 失物状态机：仅作者把 OPEN 改为 RESOLVED 或 CLOSED，终态不可重开。 */
    @Transactional
    public MutualAidPostView setLostFoundStatus(long postId, String action) {
        String normalized = action == null ? "" : action.strip().toUpperCase(Locale.ROOT);
        BusinessStatus target = switch (normalized) {
            case "RESOLVE" -> BusinessStatus.RESOLVED;
            case "CLOSE" -> BusinessStatus.CLOSED;
            default -> throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                "失物状态动作只支持 RESOLVE 或 CLOSE");
        };
        UserProfile actor = actors.requireUser();
        PostSnapshot post = postAccess.snapshot(postId);
        if (post.kind() != PostEntity.Kind.LOST_FOUND) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "该动态不是失物招领类动态");
        }
        if (post.authorId() != actor.id()) {
            throw new ApiFailure(HttpStatus.FORBIDDEN, "FORBIDDEN", "只有作者可以变更失物状态");
        }
        AppointmentEntity appointment = appointments.findByPostId(postId)
            .orElseThrow(() -> new ApiFailure(HttpStatus.NOT_FOUND, "NOT_FOUND", "失物招领记录不存在"));
        if (appointment.getKind() != Kind.LOST_FOUND) {
            throw new ApiFailure(HttpStatus.CONFLICT, "CONFLICT", "失物招领记录类型不一致");
        }
        if (appointment.isTerminal()) {
            throw new ApiFailure(HttpStatus.CONFLICT, "CONFLICT", "已解决或已关闭的失物为终态，不能重开");
        }
        String from = appointment.getBusinessStatus().name();
        Instant now = clock.instant();
        appointmentService.setStatus(appointment.getId(), new StatusRequest(target));
        logger.record(postId, actor.id(),
            target == BusinessStatus.RESOLVED ? "RESOLVE_LOST_FOUND" : "CLOSE_LOST_FOUND",
            from, target.name(), null, now);
        return view(post, appointments.findByPostId(postId).orElse(appointment),
            helpRequests.findById(postId).orElse(null), actor);
    }

    @Transactional(readOnly = true)
    public PageData<OperationLogView> logs(Long postId, int page, int pageSize) {
        actors.requireAdmin();
        var pageable = org.springframework.data.domain.PageRequest.of(page - 1, pageSize);
        var result = postId == null
            ? logger.findAll(pageable)
            : logger.findByPostId(postId, pageable);
        return new PageData<>(result.getContent().stream()
            .map(l -> new OperationLogView(l.getId(), l.getPostId(), l.getActorId(), l.getAction(),
                l.getFromStatus(), l.getToStatus(), l.getDetail(), l.getCreatedAt())).toList(),
            result.getNumber() + 1, result.getSize(), result.getTotalElements());
    }

    /** M08 只读管理列表：只列互助类动态，可按分类与状态过滤，分页 total 与过滤条件一致。 */
    @Transactional(readOnly = true)
    public PageData<AdminPostView> adminList(String kind, String status, int page, int pageSize) {
        actors.requireAdmin();
        if (page < 1 || pageSize < 1 || pageSize > 50) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "页码从 1 开始，每页 1–50 条");
        }
        PostFilter.StatusFilter filter = PostFilter.status(kind, status);
        PostEntity.Kind parsedKind = filter.kind();
        PostStatus parsedStatus = filter.status();
        if (parsedKind == PostEntity.Kind.NORMAL) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "管理列表只支持互助类动态");
        }
        Instant now = clock.instant();
        java.sql.Timestamp nowSql = java.sql.Timestamp.from(now);
        StringBuilder where = new StringBuilder(" where ")
            .append(edu.szu.moments.posts.DatabasePublicPostQuery.VISIBILITY.replace(":now", "?"))
            .append(" and coalesce(a.kind,p.kind) <> 'NORMAL' ");
        List<Object> args = new ArrayList<>();
        args.add(nowSql);
        if (parsedKind != null) {
            where.append(" and coalesce(a.kind,p.kind) = ? ");
            args.add(parsedKind.name());
        }
        if (parsedStatus != null) {
            switch (parsedKind) {
                case HELP -> {
                    where.append(" and coalesce(h.status, p.aid_status) = ? ");
                    args.add(parsedStatus == PostStatus.UNRESOLVED ? "UNRESOLVED" : "RESOLVED");
                }
                case HELP_WANTED -> {
                    if (parsedStatus == PostStatus.RECRUITING) {
                        where.append(" and a.business_status not in ('CLOSED','RESOLVED','DEADLINE_PASSED')")
                            .append(" and a.deadline > ? and a.approved_count < a.capacity ");
                        args.add(nowSql);
                    } else if (parsedStatus == PostStatus.FULL) {
                        where.append(" and a.business_status not in ('CLOSED','RESOLVED','DEADLINE_PASSED')")
                            .append(" and a.deadline > ? and a.approved_count >= a.capacity ");
                        args.add(nowSql);
                    } else if (parsedStatus == PostStatus.ENDED) {
                        where.append(" and (a.business_status in ('CLOSED','RESOLVED','DEADLINE_PASSED')")
                            .append(" or a.deadline <= ?) ");
                        args.add(nowSql);
                    }
                }
                case LOST_FOUND -> {
                    String target = switch (parsedStatus) {
                        case SEARCHING -> "OPEN";
                        case FOUND -> "RESOLVED";
                        case CLOSED -> "CLOSED";
                        default -> throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                            "失物状态只支持 寻找中、已找回、已关闭");
                    };
                    where.append(" and a.business_status = ? ");
                    args.add(target);
                }
                default -> throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "status 不适用于当前 kind");
            }
        }
        String from = " from posts p left join help_requests h on h.post_id = p.id "
            + "left join appointments a on a.post_id = p.id " + where;
        Long total = jdbc.queryForObject("select count(*)" + from, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(pageSize);
        pageArgs.add((long) (page - 1) * pageSize);
        List<AdminPostView> items = jdbc.query(
            "select p.id, p.author_id, coalesce(a.kind,p.kind) kind, p.aid_status, p.created_at, p.updated_at, "
                + "h.status help_status, a.id appointment_id, a.business_status, a.capacity, a.approved_count, a.deadline, "
                + "(select count(*) from appointment_attendance aa where aa.appointment_id = a.id) arrived_count"
                + from + " order by p.created_at desc, p.id desc limit ? offset ?",
            (rs, rowNum) -> {
                Integer capacity = (Integer) rs.getObject("capacity");
                Integer approved = (Integer) rs.getObject("approved_count");
                int arrived = rs.getInt("arrived_count");
                BusinessStatus business = rs.getString("business_status") == null ? null
                    : BusinessStatus.valueOf(rs.getString("business_status"));
                String helpStatus = rs.getString("help_status");
                PostEntity.Kind kindValue = PostEntity.Kind.valueOf(rs.getString("kind"));
                int registrationGap = capacity == null ? 0 : Math.max(0, capacity - approved);
                int arrivalGap = capacity == null ? 0 : Math.max(0, capacity - arrived);
                LocalDateTime deadline = rs.getObject("deadline", LocalDateTime.class);
                String statusText;
                if (kindValue == PostEntity.Kind.HELP) {
                    String aid = rs.getString("aid_status");
                    statusText = aid != null || helpStatus == null ? AidStatusText.help(
                        aid == null ? null : PostEntity.AidStatus.valueOf(aid))
                        : AidStatusText.help(HelpStatus.valueOf(helpStatus) == HelpStatus.UNRESOLVED
                            ? PostEntity.AidStatus.UNRESOLVED : PostEntity.AidStatus.RESOLVED);
                } else {
                    statusText = AidStatusText.appointment(kindValue, business, approved, capacity,
                        deadline == null ? null : deadline.toInstant(ZoneOffset.UTC), now);
                }
                return new AdminPostView(rs.getLong("id"), rs.getLong("author_id"),
                    kindValue,
                    helpStatus == null ? null : HelpStatus.valueOf(helpStatus),
                    rs.getString("aid_status"),
                    (Long) rs.getObject("appointment_id"), business, capacity, approved, arrived,
                    registrationGap, arrivalGap, gapStatus(business, capacity, approved, arrived),
                    rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(),
                    statusText);
            }, pageArgs.toArray());
        return new PageData<>(items, page, pageSize, total == null ? 0 : total);
    }

    private MutualAidPostView view(PostSnapshot post, AppointmentEntity appointment,
                                   HelpRequestEntity help, UserProfile viewer) {
        HelpStatus helpStatus = help == null ? null : help.getStatus();
        BusinessStatus business = appointment == null ? null : appointment.getBusinessStatus();
        Integer capacity = appointment == null ? null : appointment.getCapacity();
        Integer approved = appointment == null ? null : appointment.getApprovedCount();
        int arrived = appointment == null ? 0 : (int) jdbc.queryForObject(
            "select count(*) from appointment_attendance where appointment_id = ?", Integer.class, appointment.getId());
        int registrationGap = capacity == null ? 0 : Math.max(0, capacity - approved);
        int arrivalGap = capacity == null ? 0 : Math.max(0, capacity - arrived);
        boolean owner = viewer != null && viewer.id() != null && viewer.id() == post.authorId();
        return new MutualAidPostView(post.id(), post.authorId(), post.kind(), helpStatus,
            helpStatus == null ? null : helpStatus.name(), appointment == null ? null : appointment.getId(),
            business, capacity, approved, arrived, registrationGap, arrivalGap,
            gapStatus(business, capacity, approved, arrived), actions(post.kind(), helpStatus, business, owner),
            statusText(post, helpStatus, appointment));
    }

    private String statusText(PostSnapshot post, HelpStatus helpStatus, AppointmentEntity appointment) {
        if (post.kind() == PostEntity.Kind.HELP) {
            PostEntity.AidStatus aid = helpStatus == null ? post.aidStatus()
                : helpStatus == HelpStatus.UNRESOLVED
                    ? PostEntity.AidStatus.UNRESOLVED : PostEntity.AidStatus.RESOLVED;
            return AidStatusText.help(aid);
        }
        if (appointment == null) {
            return null;
        }
        return AidStatusText.appointment(post.kind(), appointment.getBusinessStatus(),
            appointment.getApprovedCount(), appointment.getCapacity(), appointment.getDeadline(), clock.instant());
    }

    private List<String> actions(PostEntity.Kind kind, HelpStatus helpStatus, BusinessStatus business, boolean owner) {
        if (!owner) return List.of();
        if (kind == PostEntity.Kind.HELP && helpStatus == HelpStatus.UNRESOLVED) return List.of("RESOLVE");
        if (kind == PostEntity.Kind.LOST_FOUND && business == BusinessStatus.OPEN) return List.of("RESOLVE", "CLOSE");
        return List.of();
    }

    private GapStatus gapStatus(BusinessStatus business, Integer capacity, Integer approved, int arrived) {
        if (business == BusinessStatus.RESOLVED) return GapStatus.RESOLVED;
        if (business == BusinessStatus.CLOSED || business == BusinessStatus.DEADLINE_PASSED) return GapStatus.CLOSED;
        if (capacity == null) return GapStatus.OPEN;
        if (arrived >= capacity) return GapStatus.COMPLETE;
        if (approved >= capacity) return GapStatus.FILLED;
        return GapStatus.OPEN;
    }

    private List<Long> normalizeIds(List<Long> postIds) {
        if (postIds == null || postIds.isEmpty()) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "postIds 不能为空");
        }
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        for (Long id : postIds) {
            if (id == null || id < 1) {
                throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "postIds 必须为正整数");
            }
            ids.add(id);
        }
        if (ids.size() > 100) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "单次最多查询 100 条");
        }
        return List.copyOf(ids);
    }
}
