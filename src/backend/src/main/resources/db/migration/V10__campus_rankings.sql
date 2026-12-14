-- M04 campus interaction and ranking schema. Requires V1–V9.
ALTER TABLE comments
    ADD COLUMN deleted_at DATETIME(6) NULL,
    ADD INDEX idx_comments_week (created_at, post_id, user_id);

UPDATE comments SET deleted_at = created_at WHERE status = 'DELETED';

CREATE TABLE post_likes (
    post_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    active BOOLEAN NOT NULL,
    active_since DATETIME(6),
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (post_id, user_id),
    CONSTRAINT fk_post_likes_post FOREIGN KEY (post_id) REFERENCES posts(id),
    CONSTRAINT fk_post_likes_user FOREIGN KEY (user_id) REFERENCES users(id),
    INDEX idx_post_likes_user (user_id, active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE post_like_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    post_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    active BOOLEAN NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_post_like_events_post FOREIGN KEY (post_id) REFERENCES posts(id),
    CONSTRAINT fk_post_like_events_user FOREIGN KEY (user_id) REFERENCES users(id),
    INDEX idx_post_like_events_window (occurred_at, post_id, user_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE post_rating_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    post_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    score INT NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_post_rating_events_post FOREIGN KEY (post_id) REFERENCES posts(id),
    CONSTRAINT fk_post_rating_events_user FOREIGN KEY (user_id) REFERENCES users(id),
    CONSTRAINT ck_post_rating_events_score CHECK (score BETWEEN 1 AND 5),
    INDEX idx_post_rating_events_window (occurred_at, post_id, user_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

INSERT INTO post_rating_events (post_id, user_id, score, occurred_at)
SELECT post_id, user_id, score, updated_at FROM ratings;

CREATE TABLE campus_entities (
    id BIGINT NOT NULL AUTO_INCREMENT,
    type VARCHAR(7) NOT NULL,
    name VARCHAR(100) NOT NULL,
    campus VARCHAR(64) NOT NULL DEFAULT '',
    cafeteria VARCHAR(64) NOT NULL DEFAULT '',
    floor VARCHAR(24) NOT NULL DEFAULT '',
    department VARCHAR(100) NOT NULL DEFAULT '',
    image_url VARCHAR(2048),
    location_description VARCHAR(500),
    status VARCHAR(8) NOT NULL,
    submitted_by BIGINT NOT NULL,
    reviewed_by BIGINT,
    review_reason VARCHAR(500),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    reviewed_at DATETIME(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_campus_entities_submitter FOREIGN KEY (submitted_by) REFERENCES users(id),
    CONSTRAINT fk_campus_entities_reviewer FOREIGN KEY (reviewed_by) REFERENCES users(id),
    CONSTRAINT ck_campus_entity_type CHECK (type IN ('DISH', 'TEACHER')),
    CONSTRAINT ck_campus_entity_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT ck_campus_entity_fields CHECK (
        (type='DISH' AND campus<>'' AND cafeteria<>'' AND floor<>'' AND department=''
            AND image_url IS NOT NULL AND location_description IS NOT NULL)
        OR (type='TEACHER' AND department<>'' AND campus='' AND cafeteria='' AND floor=''
            AND image_url IS NULL AND location_description IS NULL)
    ),
    CONSTRAINT uq_campus_identity UNIQUE (type, campus, cafeteria, floor, department, name),
    INDEX idx_campus_listing (status, type, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_ci;

CREATE TABLE campus_entity_likes (
    entity_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    active BOOLEAN NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (entity_id, user_id),
    CONSTRAINT fk_campus_likes_entity FOREIGN KEY (entity_id) REFERENCES campus_entities(id),
    CONSTRAINT fk_campus_likes_user FOREIGN KEY (user_id) REFERENCES users(id),
    INDEX idx_campus_likes_user (user_id, active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE campus_entity_ratings (
    entity_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    score INT NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (entity_id, user_id),
    CONSTRAINT fk_campus_ratings_entity FOREIGN KEY (entity_id) REFERENCES campus_entities(id),
    CONSTRAINT fk_campus_ratings_user FOREIGN KEY (user_id) REFERENCES users(id),
    CONSTRAINT ck_campus_rating_score CHECK (score BETWEEN 1 AND 5),
    INDEX idx_campus_ratings_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE campus_entity_comments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    entity_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    content VARCHAR(500) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    deleted_at DATETIME(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_campus_comments_entity FOREIGN KEY (entity_id) REFERENCES campus_entities(id),
    CONSTRAINT fk_campus_comments_user FOREIGN KEY (user_id) REFERENCES users(id),
    CONSTRAINT ck_campus_comment_length CHECK (CHAR_LENGTH(content) BETWEEN 1 AND 500),
    INDEX idx_campus_comments_page (entity_id, deleted_at, created_at DESC, id DESC),
    INDEX idx_campus_comments_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE weekly_post_ranking_periods (
    week_start DATE NOT NULL,
    captured_at DATETIME(6) NOT NULL,
    PRIMARY KEY (week_start)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE weekly_post_ranking_items (
    week_start DATE NOT NULL,
    position INT NOT NULL,
    post_id BIGINT NOT NULL,
    score BIGINT NOT NULL,
    PRIMARY KEY (week_start, position),
    CONSTRAINT fk_weekly_items_period FOREIGN KEY (week_start) REFERENCES weekly_post_ranking_periods(week_start),
    CONSTRAINT fk_weekly_items_post FOREIGN KEY (post_id) REFERENCES posts(id),
    CONSTRAINT ck_weekly_position CHECK (position BETWEEN 1 AND 10),
    CONSTRAINT uq_weekly_post UNIQUE (week_start, post_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE campus_ranking_months (
    month_start DATE NOT NULL,
    captured_at DATETIME(6) NOT NULL,
    PRIMARY KEY (month_start)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE campus_ranking_items (
    month_start DATE NOT NULL,
    direction VARCHAR(5) NOT NULL,
    entity_id BIGINT NOT NULL,
    position INT NOT NULL,
    contribution_average DECIMAL(8,4) NOT NULL,
    rating_average DECIMAL(3,1) NOT NULL,
    rating_count BIGINT NOT NULL,
    participant_count BIGINT NOT NULL,
    PRIMARY KEY (month_start, direction, entity_id),
    CONSTRAINT fk_campus_items_month FOREIGN KEY (month_start) REFERENCES campus_ranking_months(month_start),
    CONSTRAINT fk_campus_items_entity FOREIGN KEY (entity_id) REFERENCES campus_entities(id),
    CONSTRAINT ck_campus_direction CHECK (direction IN ('RED', 'BLACK')),
    CONSTRAINT ck_campus_position CHECK (position > 0),
    CONSTRAINT ck_campus_rating_count CHECK (rating_count >= 5),
    CONSTRAINT ck_campus_participant_count CHECK (participant_count >= rating_count),
    INDEX idx_campus_snapshot_page (month_start, direction, position)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE campus_post_associations (
    post_id BIGINT NOT NULL,
    entity_id BIGINT NOT NULL,
    PRIMARY KEY (post_id, entity_id),
    CONSTRAINT fk_campus_association_post FOREIGN KEY (post_id) REFERENCES posts(id),
    CONSTRAINT fk_campus_association_entity FOREIGN KEY (entity_id) REFERENCES campus_entities(id),
    INDEX idx_campus_association_entity (entity_id, post_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
