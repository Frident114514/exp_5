ALTER TABLE comments DROP CHECK ck_comments_content_length;
CREATE TABLE comment_images (
    media_id BIGINT PRIMARY KEY,
    comment_id BIGINT NOT NULL,
    position_no TINYINT NOT NULL,
    width INT,
    height INT,
    UNIQUE(comment_id, position_no),
    CHECK (position_no BETWEEN 0 AND 2),
    FOREIGN KEY (comment_id) REFERENCES comments(id),
    FOREIGN KEY (media_id) REFERENCES media(id)
) ENGINE=InnoDB;

CREATE TABLE comment_requests (
    user_id BIGINT NOT NULL,
    request_key VARCHAR(64) NOT NULL,
    comment_id BIGINT NOT NULL UNIQUE,
    PRIMARY KEY(user_id, request_key),
    FOREIGN KEY (comment_id) REFERENCES comments(id),
    FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
