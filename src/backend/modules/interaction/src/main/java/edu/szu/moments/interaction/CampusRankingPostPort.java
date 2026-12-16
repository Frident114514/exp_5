package edu.szu.moments.interaction;

import java.util.Map;
import java.util.Set;

/** M02-owned public visibility and confirmed post associations. All reads join the caller's transaction. */
public interface CampusRankingPostPort {
    /** Subset of the supplied IDs that can currently be shown to an anonymous visitor. */
    Set<Long> currentlyPublic(Set<Long> postIds);

    /**
     * Distinct active author IDs per requested entity, based on currently public posts
     * with an association explicitly confirmed by the author. Omit entities with no matches.
     */
    Map<Long, Set<Long>> publicAssociationAuthors(Set<Long> entityIds, java.time.Instant start, java.time.Instant end);
}
