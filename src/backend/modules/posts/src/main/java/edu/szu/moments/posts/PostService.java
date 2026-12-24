package edu.szu.moments.posts;

import java.time.Clock;
import java.util.*;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static edu.szu.moments.posts.PostModels.*;

@Service
@Transactional(readOnly = true)
public class PostService {
    private final PostRepository posts;
    private final TagRepository tags;
    private final AuthorRepository authors;
    private final PostAccess access;
    private final IdentityPort identity;
    private final MediaPort media;
    private final RatingPort ratings;
    private final AdminAuditPort audit;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PublicPostQuery publicQuery;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SensitiveWordPort words;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PostPublishRequests publishRequests;
    private final org.springframework.context.ApplicationEventPublisher events;
    /** M07 互助模块提供；M02 独立工程没有该 bean，只有创建互助动态时才需要。 */
    private PostMutualAidPort mutualAid;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setMutualAidPort(PostMutualAidPort mutualAid) {
        this.mutualAid = mutualAid;
    }

    public PostService(PostRepository posts, TagRepository tags, AuthorRepository authors,
                       PostAccess access, IdentityPort identity, MediaPort media,
                       RatingPort ratings, AdminAuditPort audit,
                       @Qualifier("postsClock") Clock clock,
                       org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
        this.posts = posts;
        this.tags = tags;
        this.authors = authors;
        this.access = access;
        this.identity = identity;
        this.media = media;
        this.ratings = ratings;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public CreatedPost create(PostChange change) {
        return create(change, null);
    }

    @Transactional
    public CreatedPost create(PostChange change, String requestId) {
        Actor actor = requireRole(Role.USER);
        identity.lockActiveActor(actor);
        if (requestId != null) {
            if (publishRequests == null) throw PostFailure.dependency();
            Long existing = publishRequests.replay(actor.id(), requestId, change);
            if (existing != null) return new CreatedPost(existing);
        }
        if (words != null) words.requireClean(change.text());
        verifyMedia(actor.id(), null, change.text(), change.mediaIds());
        var now = clock.instant();
        PostEntity.Kind kind = change.kind() == null ? PostEntity.Kind.NORMAL : change.kind();
        PostEntity post = new PostEntity(actor.id(), change.text(), kind, now);
        post.edit(change.text(), resolveTags(change.tags()), now);
        posts.saveAndFlush(post);
        media.replaceBindings(actor.id(), post.getId(), change.mediaIds(), now);
        if (kind != PostEntity.Kind.NORMAL) {
            // 与发帖同事务补建互助业务记录，避免“动态已发布但业务记录缺失”。
            if (mutualAid == null) {
                throw PostFailure.dependency();
            }
            mutualAid.attach(post.getId(), actor.id(), kind, now);
        }
        events.publishEvent(new UserActivity(actor.id()));
        if (requestId != null) publishRequests.record(actor.id(), requestId, post.getId(), change);
        return new CreatedPost(post.getId());
    }

    @Transactional
    public PostView edit(long id, PostChange change) {
        Actor actor = requireRole(Role.USER);
        identity.lockActiveActor(actor);
        PostEntity post = access.lockVisibleEntity(id);
        requireOwner(actor, post);
        String text = change.text() == null ? post.getText() : change.text();
        List<Long> mediaIds = change.mediaIds() == null
            ? mediaFor(Set.of(id)).get(id).stream().map(MediaView::id).toList()
            : change.mediaIds();
        if (words != null) words.requireClean(text);
        verifyMedia(actor.id(), id, text, mediaIds);
        var now = clock.instant();
        post.edit(text, change.tags() == null ? null : resolveTags(change.tags()), now);
        if (change.mediaIds() != null) {
            media.replaceBindings(actor.id(), id, mediaIds, now);
        }
        posts.flush();
        events.publishEvent(new UserActivity(actor.id()));
        return views(List.of(post)).getFirst();
    }

    @Transactional
    public void deleteOwn(long id) {
        Actor actor = requireRole(Role.USER);
        identity.lockActiveActor(actor);
        PostEntity post = access.lockVisibleEntity(id);
        requireOwner(actor, post);
        post.delete(clock.instant());
    }

    @Transactional
    public void deleteAsAdmin(long id) {
        Actor actor = requireRole(Role.ADMIN);
        identity.lockActiveActor(actor);
        PostEntity post = access.lockVisibleEntity(id);
        var now = clock.instant();
        post.delete(now);
        audit.recordDeletePost(actor.id(), id, now);
    }

    public PostView detail(long id) {
        var post = access.visibleEntity(id);
        var kind = access.publicKind(post);
        return withKind(views(List.of(post)).getFirst(), kind);
    }

    public PageView<PostView> publicList(PostFilter filter) {
        return publicPage(filter, PublicPostQuery.Options.latest());
    }

    public PageView<PostView> feed(PostFilter filter, PublicPostQuery.Order order,
                                   boolean friendsOnly, boolean pending, boolean unresolved) {
        return feed(filter, order, friendsOnly, pending, unresolved, null);
    }

    public PageView<PostView> feed(PostFilter filter, PublicPostQuery.Order order,
                                   boolean friendsOnly, boolean pending, boolean unresolved, String businessStatus) {
        String status = PublicPostQuery.parseBusinessStatus(filter.kind(), businessStatus);
        Long viewer = null;
        if (friendsOnly) {
            viewer = requireRole(Role.USER).id();
        } else if (order == PublicPostQuery.Order.RECOMMENDED) {
            try {
                Actor actor = identity.requireActor();
                if (actor.role() == Role.USER) viewer = actor.id();
            } catch (PostFailure failure) {
                if (failure.status() != 401) throw failure;
            }
        }
        return publicPage(filter, new PublicPostQuery.Options(order, viewer, friendsOnly, pending, unresolved, status));
    }

    private PageView<PostView> publicPage(PostFilter filter, PublicPostQuery.Options options) {
        if (publicQuery == null) {
            if (!options.equals(PublicPostQuery.Options.latest())) throw PostFailure.dependency();
            return list(filter);
        }
        var result = publicQuery.find(filter, options);
        var ids = result.items().stream().map(PublicPostQuery.Item::id).toList();
        var entities = posts.findAllById(ids).stream().collect(Collectors.toMap(PostEntity::getId, post -> post));
        var viewsById = views(ids.stream().map(entities::get).filter(Objects::nonNull).toList()).stream()
            .collect(Collectors.toMap(PostView::id, view -> view));
        var items = result.items().stream().filter(item -> viewsById.containsKey(item.id()))
            .map(item -> withKind(viewsById.get(item.id()), item.kind())).toList();
        return new PageView<>(items, filter.page(), filter.pageSize(), result.total());
    }

    private PostView withKind(PostView view, PostEntity.Kind kind) {
        return new PostView(view.id(), view.author(), view.text(), view.media(), view.tags(),
            view.createdAt(), view.updatedAt(), view.rating(), view.interaction(), kind, view.aidStatus(),
            view.visibilityStatus(), view.businessStatus(), view.statusText());
    }

    public PageView<PostView> mine(int page, int pageSize) {
        Actor actor = requireRole(Role.USER);
        return list(PostFilter.parse(null, null, null, null, actor.id(), page, pageSize));
    }

    public PageView<AdminPostView> adminList(PostFilter filter) {
        requireRole(Role.ADMIN);
        var page = publicList(filter);
        Map<Long, PublicPostQuery.AppointmentSummary> appointments = publicQuery == null || page.items().isEmpty()
            ? Map.of() : publicQuery.appointmentSummaries(page.items().stream().map(PostView::id).toList());
        var items = page.items().stream().map(post -> {
            var appointment = appointments.get(post.id());
            return appointment == null ? new AdminPostView(post, null, null, null, null)
                : new AdminPostView(post, appointment.publishAt(), appointment.deadline(),
                    appointment.capacity(), appointment.remainingCount());
        }).toList();
        return new PageView<>(items, page.page(), page.pageSize(), page.total());
    }

    private PageView<PostView> list(PostFilter filter) {
        if (filter.status() != null && filter.kind() != PostEntity.Kind.HELP) {
            // 缺人/失物的状态来自 appointments，M02 独立工程没有该数据；主工程走 PublicPostQuery。
            throw PostFailure.dependency();
        }
        var pageable = PageRequest.of(filter.page() - 1, filter.pageSize(),
            Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        var page = posts.findAll(PostSpecifications.visible(filter), pageable);
        return new PageView<>(views(page.getContent()), filter.page(), filter.pageSize(), page.getTotalElements());
    }

    private Actor requireRole(Role role) {
        Actor actor = identity.requireActor();
        if (actor == null || actor.id() < 1 || actor.role() == null) {
            throw PostFailure.unauthenticated();
        }
        if (actor.role() != role) {
            throw PostFailure.forbidden("当前角色无权执行此操作");
        }
        return actor;
    }

    private void requireOwner(Actor actor, PostEntity post) {
        if (post.getAuthorId() != actor.id()) {
            throw PostFailure.forbidden("只能管理本人动态");
        }
    }

    private void verifyMedia(long actorId, Long postId, String text, List<Long> ids) {
        if ((text == null || text.isBlank()) && ids.isEmpty()) {
            throw PostFailure.invalid("文字和媒体至少填写一项");
        }
        if (ids.size() > 9 || new HashSet<>(ids).size() != ids.size()) {
            throw PostFailure.invalid("媒体数量或 ID 无效");
        }
        if (ids.isEmpty()) {
            return;
        }
        var candidates = media.lockAndInspect(ids.stream().sorted().toList());
        if (candidates == null) {
            throw PostFailure.dependency();
        }
        Map<Long, MediaCandidate> byId = new HashMap<>();
        candidates.forEach(item -> byId.put(item.id(), item));
        int images = 0;
        int videos = 0;
        for (long id : ids) {
            MediaCandidate item = byId.get(id);
            if (item == null || item.status() == MediaStatus.DELETED) {
                throw new PostFailure(404, "NOT_FOUND", "媒体不存在");
            }
            if (item.uploadedBy() != actorId) {
                throw PostFailure.forbidden("不能使用他人上传的媒体");
            }
            if (item.postId() != null && !item.postId().equals(postId)) {
                throw PostFailure.conflict("媒体已绑定其他动态");
            }
            if (item.type() == MediaType.IMAGE) {
                images++;
            } else if (item.type() == MediaType.VIDEO) {
                videos++;
            } else {
                throw PostFailure.invalid("不支持的媒体类型");
            }
        }
        if ((images > 0 && videos > 0) || videos > 1) {
            throw PostFailure.invalid("只能选择 1–9 张图片或 1 个视频");
        }
    }

    private Set<TagEntity> resolveTags(List<String> names) {
        if (names.isEmpty()) {
            return new LinkedHashSet<>();
        }
        // 固定加锁顺序，并用数据库唯一键处理不同用户同时创建相同标签。
        names.stream().distinct().sorted().forEach(tags::insertIfAbsent);
        return new LinkedHashSet<>(tags.findByNameIn(names));
    }

    private Map<Long, List<MediaView>> mediaFor(Set<Long> ids) {
        var result = media.findByPostIds(ids);
        if (result == null || ids.stream().anyMatch(id -> result.get(id) == null)) {
            throw PostFailure.dependency();
        }
        return result;
    }

    private List<PostView> views(List<PostEntity> records) {
        if (records.isEmpty()) {
            return List.of();
        }
        Set<Long> ids = records.stream().map(PostEntity::getId).collect(Collectors.toSet());
        Set<Long> authorIds = records.stream().map(PostEntity::getAuthorId).collect(Collectors.toSet());
        var authorMap = authors.findByIdInAndStatus(authorIds, "ACTIVE").stream()
            .collect(Collectors.toMap(AuthorRecord::getId, a -> new Author(a.getId(), a.getNickname(), a.getAvatarUrl())));
        var mediaMap = mediaFor(ids);
        var appointments = publicQuery == null ? Map.<Long, PublicPostQuery.AppointmentSummary>of()
            : publicQuery.appointmentSummaries(List.copyOf(ids));
        var interactions = ratings.interactions(ids);
        var ratingMap = ratings.summarize(ids);
        if (ratingMap == null || ids.stream().anyMatch(id -> ratingMap.get(id) == null)) {
            throw PostFailure.dependency();
        }
        Map<Long, List<String>> tagMap = new HashMap<>();
        posts.findTagAssignments(ids).forEach(t ->
            tagMap.computeIfAbsent(t.postId(), ignored -> new ArrayList<>()).add(t.name()));
        return records.stream().map(post -> {
            Author author = authorMap.get(post.getAuthorId());
            if (author == null) {
                throw PostFailure.missing();
            }
            var appointment = appointments.get(post.getId());
            String visibility = appointment == null
                ? (post.getKind() == PostEntity.Kind.HELP_WANTED || post.getKind() == PostEntity.Kind.LOST_FOUND
                    ? "SCHEDULED" : "PUBLIC")
                : appointment.visibilityStatus();
            String state = appointment == null
                ? (post.getAidStatus() == null ? null : post.getAidStatus().name()) : appointment.businessStatus();
            String statusText = PostStatus.label(post.getKind(), state);
            return new PostView(post.getId(), author, post.getText(),
                List.copyOf(mediaMap.get(post.getId())),
                List.copyOf(tagMap.getOrDefault(post.getId(), List.of())),
                post.getCreatedAt(), post.getUpdatedAt(), ratingMap.get(post.getId()),
                interactions.getOrDefault(post.getId(), InteractionSummary.EMPTY), post.getKind(), post.getAidStatus(),
                visibility, state, statusText);
        }).toList();
    }
}
