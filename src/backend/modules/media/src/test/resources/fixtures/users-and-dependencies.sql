-- 仅测试夹具：提供 M01 用户表及 M02 所需的评分/审计夹具，配合 M02 posts.sql 与 M03 media.sql 验证完整外键与跨模块事务。
CREATE TABLE users (
    id BIGINT NOT NULL PRIMARY KEY,
    nickname VARCHAR(100) NOT NULL,
    avatar_key VARCHAR(36),
    role VARCHAR(16) NOT NULL,
    status VARCHAR(16) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE fixture_ratings (
    post_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    score INT NOT NULL,
    PRIMARY KEY (post_id, user_id)
) ENGINE=InnoDB;

CREATE TABLE fixture_audit (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    admin_id BIGINT NOT NULL,
    post_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL
) ENGINE=InnoDB;

-- 明信片公开可见性测试夹具：只保留明信片查询涉及的预约公开时间/可见性列（正式结构见 V8/V13）。
CREATE TABLE appointments (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    post_id BIGINT NOT NULL,
    publish_at DATETIME(6) NOT NULL,
    deadline DATETIME(6) NOT NULL,
    visibility_status VARCHAR(20) NOT NULL,
    CONSTRAINT uq_appointments_post UNIQUE (post_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
