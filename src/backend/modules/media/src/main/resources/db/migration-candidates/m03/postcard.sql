-- M03 候选迁移：记忆明信片。正式版本号由 M01 合入前登记。
-- 前置：users(id BIGINT)。明信片只存生成结果快照，动态/标签/统计一律复用现有数据与查询，不另建统计口径。
CREATE TABLE IF NOT EXISTS memory_postcards (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    week_start DATE NOT NULL,          -- 回顾目标自然周的周一（北京时间）
    week_end DATE NOT NULL,            -- 回顾目标自然周的周日（北京时间）
    title VARCHAR(64) NOT NULL,
    body TEXT NOT NULL,
    post_count INT NOT NULL DEFAULT 0, -- 由真实公开动态数统计
    top_tags VARCHAR(255) NULL,        -- 最多 3 个真实高频标签，JSON 数组字符串
    background_url VARCHAR(512) NULL,  -- 审核后的深大背景图库 URL
    source_post_ids VARCHAR(1024) NULL,-- 生成依据的动态 ID 列表，删除动态后据此失效
    status VARCHAR(16) NOT NULL DEFAULT 'READY', -- GENERATING / READY / EMPTY
    read_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_postcard_user_week (user_id, week_start),
    KEY idx_postcard_user_created (user_id, created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
