CREATE TABLE interest_catalog (
 id BIGINT NOT NULL PRIMARY KEY,
 name VARCHAR(32) NOT NULL UNIQUE,
 category VARCHAR(24) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
INSERT INTO interest_catalog(id,name,category) VALUES
(1,'球类运动','运动健康'),(2,'跑步健身','运动健康'),(3,'户外探索','运动健康'),(4,'骑行','运动健康'),(5,'游泳','运动健康'),(6,'舞蹈','运动健康'),(7,'身心健康','运动健康'),
(8,'音乐','艺术创作'),(9,'摄影摄像','艺术创作'),(10,'绘画设计','艺术创作'),(11,'手工创作','艺术创作'),(12,'文学写作','艺术创作'),(13,'书法','艺术创作'),(14,'戏剧表演','艺术创作'),
(15,'影视','娱乐文化'),(16,'动漫','娱乐文化'),(17,'游戏','娱乐文化'),(18,'桌游','娱乐文化'),(19,'阅读','娱乐文化'),(20,'历史文化','娱乐文化'),(21,'旅行','娱乐文化'),
(22,'语言学习','学习成长'),(23,'学术研究','学习成长'),(24,'竞赛实践','学习成长'),(25,'职业发展','学习成长'),(26,'创新创业','学习成长'),(27,'科普探索','学习成长'),
(28,'编程开发','科学技术'),(29,'人工智能','科学技术'),(30,'数码科技','科学技术'),(31,'机器人与硬件','科学技术'),(32,'数据分析','科学技术'),(33,'开源社区','科学技术'),
(34,'志愿公益','校园生活'),(35,'社团活动','校园生活'),(36,'美食烹饪','校园生活'),(37,'绿色环保','校园生活'),(38,'动植物','校园生活'),(39,'穿搭生活','校园生活'),(40,'校园交流','校园生活');
CREATE TABLE user_interests (
 user_id BIGINT NOT NULL, interest_id BIGINT NOT NULL,
 PRIMARY KEY(user_id,interest_id), INDEX idx_interest_users(interest_id,user_id),
 FOREIGN KEY(user_id) REFERENCES users(id), FOREIGN KEY(interest_id) REFERENCES interest_catalog(id)
) ENGINE=InnoDB;
CREATE TABLE recommendation_settings (
 user_id BIGINT NOT NULL PRIMARY KEY,
 receive_recommendations BOOLEAN NOT NULL DEFAULT TRUE,
 allow_being_recommended BOOLEAN NOT NULL DEFAULT TRUE,
 FOREIGN KEY(user_id) REFERENCES users(id),
 INDEX idx_recommendable(allow_being_recommended,user_id)
) ENGINE=InnoDB;
CREATE TABLE friend_recommendation_batches (
 user_id BIGINT NOT NULL, week_start DATE NOT NULL, generated_at DATETIME(6) NOT NULL,
 PRIMARY KEY(user_id,week_start), FOREIGN KEY(user_id) REFERENCES users(id)
) ENGINE=InnoDB;
CREATE TABLE friend_recommendations (
 user_id BIGINT NOT NULL, week_start DATE NOT NULL, candidate_id BIGINT NOT NULL,
 rank_no INT NOT NULL, mutual_count INT NOT NULL, tag_similarity DOUBLE NOT NULL,
 PRIMARY KEY(user_id,week_start,candidate_id), UNIQUE KEY uq_recommendation_rank(user_id,week_start,rank_no),
 FOREIGN KEY(user_id,week_start) REFERENCES friend_recommendation_batches(user_id,week_start),
 FOREIGN KEY(candidate_id) REFERENCES users(id),
 CHECK(rank_no BETWEEN 1 AND 5), CHECK(mutual_count>=0), CHECK(tag_similarity BETWEEN 0 AND 1)
) ENGINE=InnoDB;
