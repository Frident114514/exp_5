CREATE TABLE user_interest_state (
    user_id BIGINT NOT NULL PRIMARY KEY,
    version BIGINT NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    first_nonempty_at DATETIME(6) NULL,
    FOREIGN KEY (user_id) REFERENCES users(id),
    CHECK (version >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Historical selections have no recorded save time. This is the import time.
INSERT INTO user_interest_state (user_id, version, updated_at, first_nonempty_at)
SELECT DISTINCT user_id, 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM user_interests;

-- Existing batches may have been generated before any interest was selected.
ALTER TABLE friend_recommendation_batches
    ADD COLUMN interest_initialized BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE friend_recommendations
    ADD COLUMN interest_similarity DOUBLE NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_recommendation_interest_similarity CHECK (interest_similarity BETWEEN 0 AND 1);
ALTER TABLE friend_recommendation_pool
    ADD COLUMN interest_similarity DOUBLE NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_pool_interest_similarity CHECK (interest_similarity BETWEEN 0 AND 1);
