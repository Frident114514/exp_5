-- Existing timestamps are UTC. Preserve the last known vote for each user.
ALTER TABLE campus_entity_ratings ADD COLUMN month_start DATE;
UPDATE campus_entity_ratings SET month_start = DATE_FORMAT(updated_at + INTERVAL 8 HOUR, '%Y-%m-01');
ALTER TABLE campus_entity_ratings MODIFY month_start DATE NOT NULL,
    DROP PRIMARY KEY, ADD PRIMARY KEY (entity_id, month_start, user_id);

ALTER TABLE campus_entity_likes ADD COLUMN month_start DATE;
UPDATE campus_entity_likes SET month_start = DATE_FORMAT(updated_at + INTERVAL 8 HOUR, '%Y-%m-01');
ALTER TABLE campus_entity_likes MODIFY month_start DATE NOT NULL,
    DROP PRIMARY KEY, ADD PRIMARY KEY (entity_id, month_start, user_id);

CREATE TABLE sensitive_words (
    id BIGINT NOT NULL AUTO_INCREMENT,
    word VARCHAR(100) NOT NULL,
    normalized_word TEXT NOT NULL,
    normalized_word_hash CHAR(64) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_sensitive_words_normalized_hash UNIQUE (normalized_word_hash),
    INDEX idx_sensitive_words_enabled (enabled),
    CONSTRAINT ck_sensitive_words_word CHECK (CHAR_LENGTH(word) BETWEEN 1 AND 100)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
