CREATE TABLE IF NOT EXISTS search_hot_records (
  id BIGINT NOT NULL AUTO_INCREMENT,
  stat_date DATE NOT NULL,
  user_id BIGINT NOT NULL,
  normalized_term VARCHAR(32) NOT NULL,
  display_term VARCHAR(32) NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_search_hot_day_user_term (stat_date, user_id, normalized_term),
  KEY idx_search_hot_date_term (stat_date, normalized_term)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS search_hot_blocked_terms (
  normalized_term VARCHAR(32) NOT NULL,
  reason VARCHAR(200) NULL,
  blocked_by BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (normalized_term)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
