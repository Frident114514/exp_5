package edu.szu.moments.mutualaid;

import java.time.Instant;

import edu.szu.moments.posts.PostEntity;
import edu.szu.moments.posts.PostMutualAidPort;
import org.springframework.stereotype.Component;

/**
 * POST /posts 带 kind 时的创建期挂接：
 * - HELP：同事务补建 help_requests（UNRESOLVED）。
 * - HELP_WANTED / LOST_FOUND：分类和状态由随后的 POST /api/v1/appointments 建立，这里不预建报名记录。
 */
@Component
public class PostMutualAidAdapter implements PostMutualAidPort {
    private final HelpRequestService helpRequests;

    public PostMutualAidAdapter(HelpRequestService helpRequests) {
        this.helpRequests = helpRequests;
    }

    @Override
    public void attach(long postId, long authorId, PostEntity.Kind kind, Instant now) {
        if (kind == PostEntity.Kind.HELP) {
            helpRequests.createForPost(postId, authorId, now);
        }
    }
}
