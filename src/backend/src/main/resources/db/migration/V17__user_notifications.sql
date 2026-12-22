-- Notifications for interactions on authored posts and appointment applications.
CREATE TABLE user_notifications (
    id BIGINT NOT NULL AUTO_INCREMENT,
    recipient_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    post_id BIGINT NOT NULL,
    notification_type VARCHAR(32) NOT NULL,
    registration_id BIGINT NULL,
    registration_status VARCHAR(16) NULL,
    created_at DATETIME(6) NOT NULL,
    read_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_notification_recipient FOREIGN KEY (recipient_id) REFERENCES users (id),
    CONSTRAINT fk_notification_actor FOREIGN KEY (actor_id) REFERENCES users (id),
    CONSTRAINT fk_notification_post FOREIGN KEY (post_id) REFERENCES posts (id),
    CONSTRAINT chk_notification_type CHECK (notification_type IN (
        'POST_LIKE', 'POST_COMMENT', 'POST_RATING',
        'REGISTRATION_SUBMITTED', 'REGISTRATION_APPROVED', 'REGISTRATION_REJECTED',
        'REGISTRATION_CLOSED', 'REGISTRATION_CANCELLED'
    )),
    INDEX idx_notification_recipient_page (recipient_id, id DESC),
    INDEX idx_notification_recipient_unread (recipient_id, read_at, id DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE INDEX idx_registration_applicant_page
    ON appointment_registrations (applicant_id, updated_at DESC, id DESC);
