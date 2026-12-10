-- M07 第三周：校园互助（求助 / 缺人 / 失物）
-- 编号由 M01 登记：V8 已被 M06 appointments 占用，本迁移取 V9。
-- 说明：posts.kind / posts.aid_status 由 M02 与 M07 共同使用；M02 负责建列与公开列表过滤，M07 负责状态写入。
-- aid_status 只在 kind = 'HELP' 时有意义；缺人/失物的业务状态以 appointments.business_status 为准。

ALTER TABLE posts
    ADD COLUMN kind VARCHAR(16) NOT NULL DEFAULT 'NORMAL' AFTER status,
    ADD COLUMN aid_status VARCHAR(16) NULL AFTER kind;

ALTER TABLE posts
    ADD CONSTRAINT chk_posts_kind CHECK (kind IN ('NORMAL', 'HELP', 'HELP_WANTED', 'LOST_FOUND')),
    ADD CONSTRAINT chk_posts_aid_status CHECK (aid_status IS NULL OR aid_status IN ('UNRESOLVED', 'RESOLVED'));

CREATE INDEX idx_posts_kind_status ON posts (kind, aid_status, created_at DESC, id DESC);

CREATE TABLE help_requests (
    post_id BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,
    resolved_at DATETIME(6) NULL,
    resolved_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (post_id),
    CONSTRAINT fk_help_requests_post FOREIGN KEY (post_id) REFERENCES posts (id),
    CONSTRAINT fk_help_requests_resolver FOREIGN KEY (resolved_by) REFERENCES users (id),
    CONSTRAINT chk_help_requests_status CHECK (status IN ('UNRESOLVED', 'RESOLVED')),
    CONSTRAINT chk_help_requests_resolved CHECK (
        (status = 'UNRESOLVED' AND resolved_at IS NULL AND resolved_by IS NULL)
        OR (status = 'RESOLVED' AND resolved_at IS NOT NULL AND resolved_by IS NOT NULL)),
    INDEX idx_help_requests_status (status, created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE appointment_attendance (
    id BIGINT NOT NULL AUTO_INCREMENT,
    appointment_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    marked_by BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_attendance_appointment_user UNIQUE (appointment_id, user_id),
    CONSTRAINT fk_attendance_appointment FOREIGN KEY (appointment_id) REFERENCES appointments (id),
    CONSTRAINT fk_attendance_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_attendance_marker FOREIGN KEY (marked_by) REFERENCES users (id),
    INDEX idx_attendance_appointment (appointment_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE mutual_aid_operation_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    post_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    action VARCHAR(32) NOT NULL,
    from_status VARCHAR(24) NULL,
    to_status VARCHAR(24) NULL,
    detail VARCHAR(500) NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_aid_log_post FOREIGN KEY (post_id) REFERENCES posts (id),
    CONSTRAINT fk_aid_log_actor FOREIGN KEY (actor_id) REFERENCES users (id),
    CONSTRAINT chk_aid_log_action CHECK (action IN ('CREATE_HELP', 'RESOLVE_HELP', 'RESOLVE_LOST_FOUND',
        'CLOSE_LOST_FOUND', 'MARK_ARRIVED')),
    INDEX idx_aid_log_post (post_id, created_at DESC, id DESC),
    INDEX idx_aid_log_actor (actor_id, created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
