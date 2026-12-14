package edu.szu.moments.interaction;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Caches whether M01 has installed the unnumbered M04 candidate migration. */
@Component
public class CampusRankingSchema {
    private static final String[] TABLES = {
        "post_likes", "post_like_events", "post_rating_events", "campus_entities",
        "campus_entity_likes", "campus_entity_ratings", "campus_entity_comments",
        "weekly_post_ranking_periods", "weekly_post_ranking_items", "campus_ranking_months",
        "campus_ranking_items"
    };

    private final JdbcTemplate jdbc;
    private volatile Boolean available;

    public CampusRankingSchema(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean available() {
        Boolean current = available;
        if (Boolean.TRUE.equals(current)) return true;
        synchronized (this) {
            available = inspectSchema();
            return available;
        }
    }

    private boolean inspectSchema() {
        String placeholders = String.join(",", java.util.Collections.nCopies(TABLES.length, "?"));
        Integer tables = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables "
            + "WHERE table_schema=DATABASE() AND table_name IN (" + placeholders + ")",
            Integer.class, (Object[]) TABLES);
        Integer deletedAt = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns "
            + "WHERE table_schema=DATABASE() AND table_name='comments' AND column_name='deleted_at'", Integer.class);
        return tables != null && tables == TABLES.length && deletedAt != null && deletedAt == 1;
    }
}
