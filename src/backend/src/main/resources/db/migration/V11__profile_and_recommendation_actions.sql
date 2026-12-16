ALTER TABLE users ADD COLUMN avatar_key VARCHAR(36) NULL,
 ADD UNIQUE KEY uq_user_avatar_key (avatar_key);

CREATE TABLE friend_recommendation_pool (
 user_id BIGINT NOT NULL, week_start DATE NOT NULL, candidate_id BIGINT NOT NULL,
 rank_no INT NOT NULL, mutual_count INT NOT NULL, tag_similarity DOUBLE NOT NULL,
 state VARCHAR(12) NOT NULL,
 PRIMARY KEY(user_id,week_start,candidate_id),
 UNIQUE KEY uq_pool_rank(user_id,week_start,rank_no),
 KEY idx_pool_state(user_id,week_start,state,rank_no),
 FOREIGN KEY(user_id,week_start) REFERENCES friend_recommendation_batches(user_id,week_start),
 FOREIGN KEY(candidate_id) REFERENCES users(id),
 CHECK(state IN ('WAITING','SHOWN','REJECTED','ACCEPTED')),
 CHECK(rank_no BETWEEN 1 AND 1000)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO friend_recommendation_pool
 SELECT user_id,week_start,candidate_id,rank_no,mutual_count,tag_similarity,'SHOWN'
 FROM friend_recommendations;
