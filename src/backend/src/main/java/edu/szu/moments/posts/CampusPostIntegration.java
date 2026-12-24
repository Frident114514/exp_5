package edu.szu.moments.posts;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import edu.szu.moments.interaction.CampusRankingPostPort;
import edu.szu.moments.media.search.CampusEntityCatalogPort;
import edu.szu.moments.media.search.SearchModels.CampusEntityItem;
import edu.szu.moments.media.search.SearchModels.TargetType;
import edu.szu.moments.posts.PostModels.Role;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CampusPostIntegration implements CampusRankingPostPort, CampusEntityCatalogPort {
    private static final String PUBLIC_POSTS = " JOIN posts p ON p.id=link.post_id "
        + "LEFT JOIN appointments a ON a.post_id=p.id WHERE " + DatabasePublicPostQuery.VISIBILITY;

    private final NamedParameterJdbcTemplate jdbc;
    private final PostAccess posts;
    private final IdentityPort identity;
    private final Clock clock;

    public CampusPostIntegration(NamedParameterJdbcTemplate jdbc, PostAccess posts, IdentityPort identity,
                                 @Qualifier("postsClock") Clock clock) {
        this.jdbc = jdbc;
        this.posts = posts;
        this.identity = identity;
        this.clock = clock;
    }

    @Override
    public Set<Long> currentlyPublic(Set<Long> postIds) {
        if (postIds.isEmpty()) return Set.of();
        return new HashSet<>(jdbc.queryForList("SELECT p.id FROM posts p LEFT JOIN appointments a ON a.post_id=p.id WHERE "
            + DatabasePublicPostQuery.VISIBILITY + " AND p.id IN (:ids)", queryParameters(postIds), Long.class));
    }

    @Override
    public Map<Long, Set<Long>> publicAssociationAuthors(Set<Long> entityIds, java.time.Instant start, java.time.Instant end) {
        if (entityIds.isEmpty()) return Map.of();
        var params = new HashMap<>(queryParameters(entityIds));
        params.put("start", Timestamp.from(start));
        params.put("end", Timestamp.from(end));
        return jdbc.query("SELECT DISTINCT link.entity_id,p.author_id FROM campus_post_associations link"
            + PUBLIC_POSTS + " AND link.entity_id IN (:ids) AND p.created_at>=:start AND p.created_at<:end", params, rs -> {
                Map<Long, Set<Long>> authors = new HashMap<>();
                while (rs.next()) {
                    authors.computeIfAbsent(rs.getLong(1), ignored -> new HashSet<>()).add(rs.getLong(2));
                }
                return authors;
            });
    }

    @Override
    public List<CampusEntityItem> listActiveEntities() {
        return jdbc.query("""
            (SELECT id,type,name,department,campus,cafeteria,floor,image_url
             FROM campus_entities WHERE status='APPROVED' AND type='DISH' ORDER BY id LIMIT 200)
            UNION ALL
            (SELECT id,type,name,department,campus,cafeteria,floor,image_url
             FROM campus_entities WHERE status='APPROVED' AND type='TEACHER' ORDER BY id LIMIT 200)
            ORDER BY type,id
            """, (rs, row) -> {
                TargetType type = TargetType.valueOf(rs.getString("type"));
                List<String> terms = type == TargetType.TEACHER ? List.of(rs.getString("department"))
                    : List.of(rs.getString("campus"), rs.getString("cafeteria"), rs.getString("floor"));
                return new CampusEntityItem(type, rs.getLong("id"), rs.getString("name"),
                    String.join(" · ", terms), terms, rs.getString("image_url"));
            });
    }

    @Transactional
    public void changeAssociation(long postId, long entityId, boolean active) {
        if (postId < 1 || entityId < 1) throw PostFailure.invalid("动态和条目 ID 必须为正整数");
        var actor = identity.requireActor();
        if (actor.role() != Role.USER) throw PostFailure.forbidden("仅普通用户可关联校园条目");
        identity.lockActiveActor(actor);
        var post = posts.lockVisibleEntity(postId);
        if (post.getAuthorId() != actor.id()) throw PostFailure.forbidden("只能修改本人动态的关联");
        var params = Map.of("postId", postId, "entityId", entityId);
        if (!active) {
            jdbc.update("DELETE FROM campus_post_associations WHERE post_id=:postId AND entity_id=:entityId", params);
            return;
        }
        posts.publicKind(post);
        List<String> approved = jdbc.queryForList("SELECT type FROM campus_entities WHERE id=:entityId "
            + "AND status='APPROVED' FOR SHARE", params, String.class);
        if (approved.isEmpty()) throw PostFailure.missing();
        if (!"TEACHER".equals(approved.getFirst())) throw PostFailure.invalid("菜品无需关联动态");
        jdbc.update("INSERT INTO campus_post_associations(post_id,entity_id) VALUES (:postId,:entityId) "
            + "ON DUPLICATE KEY UPDATE entity_id=campus_post_associations.entity_id", params);
    }

    private Map<String, Object> queryParameters(Set<Long> ids) {
        return Map.of("ids", ids, "now", Timestamp.from(clock.instant()));
    }
}
