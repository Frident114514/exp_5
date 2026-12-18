package edu.szu.moments.mediatest;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.*;

/**
 * 验证正式迁移 V16 能在已有旧库（V1~V15 既有表与数据）上升级：不影响旧数据、创建明信片表、
 * 唯一键/外键/非空约束有效、重复 migrate 幂等。测试直接使用主工程正式迁移 SQL 文件。
 */
class PostcardMigrationUpgradeTest {
    @TempDir
    Path tempDir;

    @Test
    void appliesFormalV16OnExistingDatabaseWithoutTouchingOldData() throws Exception {
        String url = "jdbc:h2:mem:m03_postcard_upgrade;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        // 模拟旧库基线（已有 users / posts 及历史数据），尚未有 memory_postcards。
        String baseline = """
            CREATE TABLE users (
                id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                account VARCHAR(32) NOT NULL,
                nickname VARCHAR(32) NOT NULL,
                role VARCHAR(16) NOT NULL DEFAULT 'USER',
                status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'
            );
            CREATE TABLE posts (
                id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                author_id BIGINT NOT NULL,
                text TEXT NOT NULL,
                status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
                kind VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
                created_at DATETIME(6) NOT NULL
            );
            INSERT INTO users(id, account, nickname, role, status) VALUES (1, 'old_user', '旧用户', 'USER', 'ACTIVE');
            INSERT INTO posts(id, author_id, text, status, kind, created_at)
                VALUES (9, 1, '历史动态', 'ACTIVE', 'NORMAL', TIMESTAMP '2026-12-10 10:00:00');
            """;
        Files.writeString(tempDir.resolve("V1__baseline_old.sql"), baseline, StandardCharsets.UTF_8);
        TestMigrations.copyPostcardFormal(tempDir.resolve("V2__memory_postcards.sql"), true);

        Flyway flyway = Flyway.configure()
            .dataSource(url, "sa", "")
            .locations("filesystem:" + tempDir)
            .load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2);

        // 旧数据保持不变
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id = 1", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM posts WHERE id = 9 AND text = '历史动态'", Integer.class))
            .isEqualTo(1);
        // 新表及 Flyway 历史已生效
        assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '2' AND success = TRUE", Integer.class))
            .isEqualTo(1);
        assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM information_schema.tables WHERE LOWER(table_name) = 'memory_postcards'", Integer.class))
            .isEqualTo(1);

        // 可正常写入且与实体列匹配（body 为 VARCHAR(2000)）
        Timestamp now = Timestamp.from(Instant.parse("2026-12-18T10:00:00Z"));
        jdbc.update("""
            INSERT INTO memory_postcards(user_id, week_start, week_end, title, body, post_count, top_tags,
                background_url, source_post_ids, status, created_at, updated_at)
            VALUES (1, DATE '2026-12-07', DATE '2026-12-13', '这一周的校园', '正文', 1, '["校园"]',
                '/api/v1/media/postcard-background/cover?name=szu-library.jpg', '9', 'READY', ?, ?)
            """, now, now);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM memory_postcards WHERE user_id = 1", Integer.class))
            .isEqualTo(1);

        // 唯一键：同一用户同一自然周只能一张
        assertThatThrownBy(() -> jdbc.update("""
            INSERT INTO memory_postcards(user_id, week_start, week_end, title, body, post_count, status, created_at, updated_at)
            VALUES (1, DATE '2026-12-07', DATE '2026-12-13', '重复', '正文', 1, 'READY', ?, ?)
            """, now, now)).isInstanceOf(DataIntegrityViolationException.class);

        // 外键：不存在的用户被拒绝
        assertThatThrownBy(() -> jdbc.update("""
            INSERT INTO memory_postcards(user_id, week_start, week_end, title, body, post_count, status, created_at, updated_at)
            VALUES (999, DATE '2026-12-07', DATE '2026-12-13', '孤儿', '正文', 1, 'READY', ?, ?)
            """, now, now)).isInstanceOf(DataIntegrityViolationException.class);

        // 再次 migrate 不重复执行
        assertThat(Flyway.configure().dataSource(url, "sa", "").locations("filesystem:" + tempDir).load()
            .migrate().migrationsExecuted).isZero();
    }
}
