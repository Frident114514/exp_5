CREATE TABLE post_publish_requests (
    author_id BIGINT NOT NULL,
    request_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    post_id BIGINT NOT NULL,
    payload JSON NOT NULL,
    PRIMARY KEY (author_id, request_id),
    FOREIGN KEY (author_id) REFERENCES users(id),
    FOREIGN KEY (post_id) REFERENCES posts(id)
) ENGINE=InnoDB;

CREATE TABLE post_feed_interest_snapshots (
    user_id BIGINT NOT NULL,
    week_start DATE NOT NULL,
    interest_ids JSON NOT NULL,
    PRIMARY KEY (user_id, week_start),
    FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB;
