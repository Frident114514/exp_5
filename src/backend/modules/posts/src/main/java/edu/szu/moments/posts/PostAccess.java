package edu.szu.moments.posts;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import edu.szu.moments.posts.PostModels.PostState;

/** M03/M04 的轻量读取入口，不依赖媒体或互动服务，避免循环依赖。 */
@Service
public class PostAccess {
    private final PostRepository posts;
    private final AuthorRepository authors;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PublicPostQuery publicQuery;

    public PostAccess(PostRepository posts, AuthorRepository authors) {
        this.posts = posts;
        this.authors = authors;
    }

    @Transactional(readOnly = true)
    public PostState requireVisible(long id) {
        PostEntity post = publicEntity(id);
        return new PostState(post.getId(), post.getAuthorId());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public PostState lockVisibleForInteraction(long id) {
        PostEntity post = check(posts.lockByIdForInteraction(id).orElseThrow(PostFailure::missing));
        publicKind(post);
        return new PostState(post.getId(), post.getAuthorId());
    }

    @Transactional(readOnly = true)
    public PostState requireActiveForAppointment(long id) {
        PostEntity post = visibleEntity(id);
        return new PostState(post.getId(), post.getAuthorId());
    }

    PostEntity publicEntity(long id) {
        PostEntity post = visibleEntity(id);
        publicKind(post);
        return post;
    }

    PostEntity.Kind publicKind(PostEntity post) {
        if (publicQuery == null) return post.getKind();
        var kind = publicQuery.visibleKind(post.getId());
        if (kind == null) throw PostFailure.missing();
        return kind;
    }

    @Transactional(readOnly = true)
    public PostModels.PostSnapshot publicSnapshot(long id) {
        PostEntity post = visibleEntity(id);
        return new PostModels.PostSnapshot(id, post.getAuthorId(), publicKind(post), post.getAidStatus());
    }

    /** 供 M07 读取分类与求助状态；不改变 requireVisible 的既有语义。 */
    @Transactional(readOnly = true)
    public PostModels.PostSnapshot snapshot(long id) {
        PostEntity post = visibleEntity(id);
        return new PostModels.PostSnapshot(post.getId(), post.getAuthorId(), post.getKind(), post.getAidStatus());
    }

    /** 仅供互助模块复用：调用方必须已持有同一事务，并自行完成作者校验。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void setAidStatus(long id, PostEntity.AidStatus status, java.time.Instant now) {
        if (posts.updateAidStatus(id, status, now) != 1) {
            throw PostFailure.missing();
        }
    }

    PostEntity visibleEntity(long id) {
        return check(posts.findById(id).orElseThrow(PostFailure::missing));
    }

    PostEntity lockVisibleEntity(long id) {
        return check(posts.lockById(id).orElseThrow(PostFailure::missing));
    }

    private PostEntity check(PostEntity post) {
        if (post.getStatus() != PostEntity.Status.ACTIVE
                || !authors.existsByIdAndStatus(post.getAuthorId(), "ACTIVE")) {
            throw PostFailure.missing();
        }
        return post;
    }
}

