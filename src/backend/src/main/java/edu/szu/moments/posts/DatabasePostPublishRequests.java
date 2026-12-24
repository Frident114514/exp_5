package edu.szu.moments.posts;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class DatabasePostPublishRequests implements PostPublishRequests {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public DatabasePostPublishRequests(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    @Override
    public Long replay(long authorId, String requestId, PostChange change) {
        return db.query("""
            SELECT post_id,payload FROM post_publish_requests
            WHERE author_id=? AND request_id=? FOR UPDATE
            """, rows -> {
            if (!rows.next()) return null;
            try {
                if (!json.readValue(rows.getString("payload"), PostChange.class).equals(change)) {
                    throw PostFailure.conflict("同一发布请求不能更改内容");
                }
                return rows.getLong("post_id");
            } catch (JsonProcessingException failure) {
                throw new IllegalStateException("Invalid stored post publish request", failure);
            }
        }, authorId, requestId);
    }

    @Override
    public void record(long authorId, String requestId, long postId, PostChange change) {
        try {
            db.update("INSERT INTO post_publish_requests(author_id,request_id,post_id,payload) VALUES (?,?,?,?)",
                authorId, requestId, postId, json.writeValueAsString(change));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Cannot encode post publish request", failure);
        }
    }
}
