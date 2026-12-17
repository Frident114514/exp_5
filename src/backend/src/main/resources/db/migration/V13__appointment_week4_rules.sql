-- M06 第四周：报名条件快照、截止关闭原因、物品库存与报名名额分离。
-- V8 已用于第三周预约表，本迁移不修改旧版本；当前共享库实际为 MySQL 8.0.41，8.4 仅做期末隔离验证。

ALTER TABLE appointments
    ADD COLUMN condition_version INT NOT NULL DEFAULT 1 AFTER condition_note,
    ADD CONSTRAINT chk_appointments_condition_version CHECK (condition_version >= 1);

ALTER TABLE appointment_registrations
    DROP CHECK chk_registration_status,
    ADD COLUMN condition_version INT NOT NULL DEFAULT 1 AFTER cancel_source,
    ADD COLUMN submitted_allowed_accounts TEXT NULL AFTER condition_version,
    ADD COLUMN submitted_allowed_user_ids TEXT NULL AFTER submitted_allowed_accounts,
    ADD COLUMN submitted_condition_note VARCHAR(500) NULL AFTER submitted_allowed_user_ids,
    ADD COLUMN applicant_note VARCHAR(1000) NULL AFTER submitted_condition_note,
    ADD COLUMN close_reason VARCHAR(200) NULL AFTER cancelled_at,
    ADD CONSTRAINT chk_registration_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED', 'CLOSED')),
    ADD CONSTRAINT chk_registration_condition_version CHECK (condition_version >= 1),
    ADD CONSTRAINT chk_registration_applicant_note CHECK (applicant_note IS NULL OR CHAR_LENGTH(applicant_note) <= 1000),
    ADD CONSTRAINT chk_registration_close_reason CHECK (status <> 'CLOSED' OR (close_reason IS NOT NULL AND CHAR_LENGTH(close_reason) > 0));

-- 兼容已存在的第三周报名：以当前预约条件补一份可审核快照。
UPDATE appointment_registrations r
JOIN appointments a ON a.id = r.appointment_id
SET r.condition_version = a.condition_version,
    r.submitted_allowed_accounts = a.allowed_accounts,
    r.submitted_allowed_user_ids = a.allowed_user_ids,
    r.submitted_condition_note = a.condition_note;

CREATE TABLE appointment_item_inventories (
    appointment_id BIGINT NOT NULL,
    quantity INT NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (appointment_id),
    CONSTRAINT fk_item_inventory_appointment FOREIGN KEY (appointment_id) REFERENCES appointments (id),
    CONSTRAINT chk_item_inventory_nonnegative CHECK (quantity >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE appointment_item_inventory_adjustments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    appointment_id BIGINT NOT NULL,
    delta INT NOT NULL,
    quantity_before INT NOT NULL,
    quantity_after INT NOT NULL,
    reason VARCHAR(200) NOT NULL,
    operator_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_item_inventory_log_appointment FOREIGN KEY (appointment_id) REFERENCES appointments (id),
    CONSTRAINT fk_item_inventory_log_operator FOREIGN KEY (operator_id) REFERENCES users (id),
    CONSTRAINT chk_item_inventory_log_counts CHECK (
        quantity_before >= 0 AND quantity_after >= 0 AND delta <> 0
        AND quantity_after = quantity_before + delta
    ),
    INDEX idx_item_inventory_log_appointment (appointment_id, created_at DESC, id DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
