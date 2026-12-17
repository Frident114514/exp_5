package edu.szu.moments.mutualaid;

import java.time.Instant;
import java.util.*;

import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.appointments.AidStatusText;
import edu.szu.moments.appointments.AppointmentModels;
import edu.szu.moments.mutualaid.MutualAidModels.*;
import edu.szu.moments.posts.PostAccess;
import edu.szu.moments.posts.PostEntity;
import edu.szu.moments.posts.PostFailure;
import edu.szu.moments.posts.PostModels.PostSnapshot;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 求助状态：UNRESOLVED → RESOLVED，且不可重开。
 * “同一问题再次出现”只能发新帖；本模块不提供 reopen 接口，也不接受把状态写回 UNRESOLVED。
 */
@Service
public class HelpRequestService {
    private final HelpRequestRepository helpRequests;
    private final PostAccess postAccess;
    private final MutualAidActorProvider actors;
    private final OperationLogger logger;
    private final java.time.Clock clock;

    public HelpRequestService(HelpRequestRepository helpRequests, PostAccess postAccess,
                              MutualAidActorProvider actors, OperationLogger logger,
                              @Qualifier("mutualAidClock") java.time.Clock clock) {
        this.helpRequests = helpRequests;
        this.postAccess = postAccess;
        this.actors = actors;
        this.logger = logger;
        this.clock = clock;
    }

    /** 由 POST /posts 带 kind=HELP 时调用，与发帖同一事务。 */
    @Transactional
    public void createForPost(long postId, long authorId, Instant now) {
        HelpRequestEntity entity = new HelpRequestEntity(postId, now);
        helpRequests.save(entity);
        logger.record(postId, authorId, "CREATE_HELP", null, HelpStatus.UNRESOLVED.name(),
            null, now);
    }

    @Transactional(readOnly = true)
    public HelpRequestView get(long postId) {
        PostSnapshot post = postAccess.snapshot(postId);
        requireHelpKind(post);
        HelpRequestEntity entity = helpRequests.findById(postId)
            .orElseThrow(() -> new ApiFailure(HttpStatus.NOT_FOUND, "NOT_FOUND", "求助记录不存在"));
        return view(entity);
    }

    @Transactional(readOnly = true)
    public List<HelpRequestView> batch(List<Long> postIds) {
        List<Long> ids = normalizeIds(postIds);
        Map<Long, HelpRequestEntity> found = new HashMap<>();
        helpRequests.findByPostIdIn(ids).forEach(entity -> found.put(entity.getPostId(), entity));
        List<HelpRequestView> result = new ArrayList<>();
        for (long id : ids) {
            try {
                if (postAccess.snapshot(id).kind() != PostEntity.Kind.HELP) continue;
            } catch (PostFailure invisible) {
                continue; // 已删除或被禁用作者的动态在批量结果中直接省略
            }
            HelpRequestEntity entity = found.get(id);
            if (entity != null) result.add(view(entity));
        }
        return result;
    }

    @Transactional
    public HelpRequestView resolve(long postId, String action) {
        String normalized = action == null ? "" : action.strip().toUpperCase(Locale.ROOT);
        if (!"RESOLVE".equals(normalized)) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "求助状态动作只支持 RESOLVE");
        }
        var actor = actors.requireUser();
        PostSnapshot post = postAccess.snapshot(postId);
        requireHelpKind(post);
        if (post.authorId() != actor.id()) {
            throw new ApiFailure(HttpStatus.FORBIDDEN, "FORBIDDEN", "只有作者可以标记求助已解决");
        }
        HelpRequestEntity entity = helpRequests.lockByPostId(postId)
            .orElseThrow(() -> new ApiFailure(HttpStatus.NOT_FOUND, "NOT_FOUND", "求助记录不存在"));
        if (entity.getStatus() == HelpStatus.RESOLVED) {
            throw new ApiFailure(HttpStatus.CONFLICT, "CONFLICT", "求助已解决，不能重新打开；请发布新动态");
        }
        Instant now = clock.instant();
        entity.resolve(actor.id(), now);
        postAccess.setAidStatus(postId, PostEntity.AidStatus.RESOLVED, now);
        helpRequests.save(entity);
        logger.record(postId, actor.id(), "RESOLVE_HELP", HelpStatus.UNRESOLVED.name(),
            HelpStatus.RESOLVED.name(), null, now);
        return view(entity);
    }

    private void requireHelpKind(PostSnapshot post) {
        if (post.kind() != PostEntity.Kind.HELP) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "该动态不是求助类动态");
        }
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

    private HelpRequestView view(HelpRequestEntity entity) {
        return new HelpRequestView(entity.getPostId(), entity.getStatus(), entity.getResolvedAt(),
            entity.getResolvedBy(), entity.getCreatedAt(), entity.getUpdatedAt(),
            AidStatusText.help(entity.getStatus() == HelpStatus.UNRESOLVED
                ? PostEntity.AidStatus.UNRESOLVED : PostEntity.AidStatus.RESOLVED));
    }
}
