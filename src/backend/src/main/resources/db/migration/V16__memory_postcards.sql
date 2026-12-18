-- M03 第5周：记忆明信片（正式迁移，V16）。前置：users(id BIGINT)。
-- 只存生成结果快照；数量、标签、时间均由数据库按当前公开可见动态实时统计。
CREATE TABLE memory_postcards (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    week_start DATE NOT NULL,          -- 回顾目标自然周的周一（北京时间）
    week_end DATE NOT NULL,            -- 回顾目标自然周的周日（北京时间）
    title VARCHAR(64) NOT NULL,
    body VARCHAR(2000) NOT NULL,
    post_count INT NOT NULL DEFAULT 0, -- 由真实公开动态总数统计
    top_tags VARCHAR(255) NULL,        -- 最多 3 个真实高频标签，JSON 数组字符串
    background_url VARCHAR(512) NULL,  -- 审核后的深圳大学背景图库 URL
    source_post_ids VARCHAR(1024) NULL,-- 生成依据的动态 ID 列表，失效时据此校验
    status VARCHAR(16) NOT NULL DEFAULT 'READY', -- GENERATING / READY / EMPTY
    read_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_postcard_user_week UNIQUE (user_id, week_start),
    CONSTRAINT fk_postcard_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT ck_postcard_status CHECK (status IN ('GENERATING', 'READY', 'EMPTY')),
    CONSTRAINT ck_postcard_post_count CHECK (post_count >= 0),
    INDEX idx_postcard_user_created (user_id, created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
