package edu.szu.moments.interaction;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

import edu.szu.moments.posts.AdminAuditPort;
import edu.szu.moments.posts.IdentityPort;
import edu.szu.moments.posts.MediaPort;
import edu.szu.moments.posts.PostFailure;
import edu.szu.moments.posts.PostModels.Actor;
import edu.szu.moments.posts.PostModels.MediaCandidate;
import edu.szu.moments.posts.PostModels.MediaView;
import edu.szu.moments.posts.PostModels.MediaStatus;
import edu.szu.moments.posts.PostModels.MediaType;
import edu.szu.moments.posts.PostModels.Role;

@TestConfiguration(proxyBeanMethods = false)
public class InteractionTestConfiguration {
    @Bean
    InteractionTestPorts interactionTestPorts(JdbcTemplate jdbc) {
        return new InteractionTestPorts(jdbc);
    }

    public static final class InteractionTestPorts implements IdentityPort, MediaPort, DishImages, AdminAuditPort,
            CampusRankingPostPort {
        private final JdbcTemplate jdbc;
        private final ThreadLocal<Actor> currentActor = new ThreadLocal<>();
        private final Map<Long, Set<Long>> associationAuthors = new HashMap<>();
        private Set<Long> hiddenPosts = Set.of();

        InteractionTestPorts(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        public void as(long id, Role role) {
            currentActor.set(new Actor(id, role));
        }

        public void logout() {
            currentActor.remove();
        }

        public void setAssociationAuthors(Map<Long, Set<Long>> authors) {
            associationAuthors.clear();
            associationAuthors.putAll(authors);
        }

        public void setHiddenPosts(Set<Long> postIds) {
            hiddenPosts = Set.copyOf(postIds);
        }

        @Override
        public Actor requireActor() {
            Actor actor = currentActor.get();
            if (actor == null) {
                throw PostFailure.unauthenticated();
            }
            validate(actor, false);
            return actor;
        }

        @Override
        public void lockActiveActor(Actor actor) {
            validate(actor, true);
        }

        private void validate(Actor actor, boolean lock) {
            var rows = jdbc.queryForList("SELECT role, status FROM users WHERE id = ?" + (lock ? " FOR UPDATE" : ""),
                actor.id());
            if (rows.isEmpty() || !"ACTIVE".equals(rows.getFirst().get("status"))
                    || !actor.role().name().equals(rows.getFirst().get("role"))) {
                throw PostFailure.unauthenticated();
            }
        }

        @Override
        public List<MediaCandidate> lockAndInspect(List<Long> mediaIds) {
            return mediaIds.stream().map(id -> new MediaCandidate(id, 22, null,
                MediaType.IMAGE, MediaStatus.PENDING)).toList();
        }

        @Override
        public void claim(long actorId, long mediaId, Instant now) {}

        @Override
        public void release(long actorId, long entityId, String url, Instant now) {}

        @Override
        public void replaceBindings(long actorId, long postId, List<Long> mediaIds, Instant now) {}

        @Override
        public Map<Long, List<MediaView>> findByPostIds(Set<Long> postIds) {
            return postIds.stream().collect(java.util.stream.Collectors.toMap(id -> id, id -> List.of()));
        }

        @Override
        public void recordDeletePost(long adminId, long postId, Instant occurredAt) {}

        @Override
        public Set<Long> currentlyPublic(Set<Long> postIds) {
            return postIds.stream().filter(id -> !hiddenPosts.contains(id))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        }

        @Override
        public Map<Long, Set<Long>> publicAssociationAuthors(Set<Long> entityIds, java.time.Instant start, java.time.Instant end) {
            Map<Long, Set<Long>> result = new HashMap<>();
            entityIds.forEach(id -> {
                Set<Long> authors = associationAuthors.get(id);
                if (authors != null && !authors.isEmpty()) result.put(id, Set.copyOf(authors));
            });
            return result;
        }
    }
}
