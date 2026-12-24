package edu.szu.moments.interaction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.sql.Timestamp;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

import edu.szu.moments.interaction.InteractionTestConfiguration.InteractionTestPorts;
import edu.szu.moments.posts.PostAccess;
import edu.szu.moments.posts.PostService;
import edu.szu.moments.posts.PostModels.Role;

@SpringBootTest(classes = InteractionHttpIntegrationTest.TestApplication.class, properties = {
    "spring.flyway.enabled=false",
    "spring.jpa.hibernate.ddl-auto=validate",
    "spring.jpa.properties.hibernate.jdbc.time_zone=UTC"
})
@AutoConfigureMockMvc(addFilters = false)
class InteractionHttpIntegrationTest {
    private static final String NOW = "2026-11-26 12:00:00.123456";

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({edu.szu.moments.posts.PostsModuleConfiguration.class,
        InteractionModuleConfiguration.class, InteractionTestConfiguration.class})
    static class TestApplication {
        @Bean
        @Qualifier("interactionClock")
        @org.springframework.context.annotation.Primary
        TestClock testInteractionClock() { return new TestClock(); }
    }

    static class TestClock extends Clock {
        private volatile Instant instant = Instant.parse("2026-12-10T04:00:00Z");
        @Override public Instant instant() { return instant; }
        @Override public ZoneId getZone() { return java.time.ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        void set(Instant value) { instant = value; }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired InteractionService service;
    @Autowired InteractionTestPorts ports;
    @Autowired CampusRankingService campus;
    @Autowired TestClock testClock;
    @Autowired PostAccess posts;
    @Autowired PostService postService;
    @Autowired PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void prepareSchema(DynamicPropertyRegistry properties) throws IOException {
        String url = requiredEnv("M04_TEST_DB_URL");
        String user = requiredEnv("M04_TEST_DB_USER");
        String password = requiredEnv("M04_TEST_DB_PASSWORD");
        Path versions = Files.createTempDirectory("m04-http-migrations-");
        Path v1 = versions.resolve("V1__test_users.sql");
        Path v2 = versions.resolve("V2__m02_posts.sql");
        Path v3 = versions.resolve("V3__m04_interaction.sql");
        Path v4 = versions.resolve("V4__m04_campus_rankings.sql");
        try (var users = InteractionHttpIntegrationTest.class.getResourceAsStream("/fixtures/users.sql")) {
            Files.copy(users, v1);
            Files.copy(Path.of("../posts/src/main/resources/db/migration-candidates/m02/posts.sql"), v2);
            Files.copy(Path.of("src/main/resources/db/migration-candidates/m04/interaction.sql"), v3);
            Files.copy(Path.of("src/main/resources/db/migration-candidates/m04/campus_rankings.sql"), v4);
            Files.copy(Path.of("../../src/main/resources/db/migration/V12__monthly_votes_and_sensitive_words.sql"),
                versions.resolve("V5__monthly_votes_and_sensitive_words.sql"));
            Flyway flyway = Flyway.configure().dataSource(url, user, password).locations("filesystem:" + versions).load();
            flyway.migrate();
            assertThat(flyway.info().applied()).hasSize(5);
        } finally {
            Files.deleteIfExists(versions.resolve("V5__monthly_votes_and_sensitive_words.sql"));
            Files.deleteIfExists(v3);
            Files.deleteIfExists(v4);
            Files.deleteIfExists(v2);
            Files.deleteIfExists(v1);
            Files.delete(versions);
        }
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> user);
        properties.add("spring.datasource.password", () -> password);
    }

    @BeforeEach
    void seed() {
        testClock.set(Instant.parse("2026-12-10T04:00:00Z"));
        ports.logout();
        ports.setAssociationAuthors(java.util.Map.of());
        ports.setHiddenPosts(java.util.Set.of());
        db.update("DELETE FROM campus_ranking_items");
        db.update("DELETE FROM campus_ranking_months");
        db.update("DELETE FROM weekly_post_ranking_items");
        db.update("DELETE FROM weekly_post_ranking_periods");
        db.update("DELETE FROM campus_entity_comments");
        db.update("DELETE FROM campus_entity_ratings");
        db.update("DELETE FROM campus_entity_likes");
        db.update("DELETE FROM campus_entities");
        db.update("DELETE FROM post_like_events");
        db.update("DELETE FROM post_rating_events");
        db.update("DELETE FROM post_likes");
        db.update("DELETE FROM comments");
        db.update("DELETE FROM ratings");
        db.update("DELETE FROM post_tags");
        db.update("DELETE FROM posts");
        db.update("DELETE FROM users");
        db.update("INSERT INTO users(id,nickname,role,status) VALUES "
            + "(11,'作者','USER','ACTIVE'),(22,'甲','USER','ACTIVE'),"
            + "(33,'乙','USER','ACTIVE'),(44,'管理员','ADMIN','ACTIVE'),"
            + "(55,'丙','USER','ACTIVE'),(66,'丁','USER','ACTIVE'),(77,'戊','USER','ACTIVE')");
        db.update("INSERT INTO posts(id,author_id,text,created_at,updated_at) VALUES "
            + "(101,11,'动态一',?,?),(102,33,'动态二',?,?)", NOW, NOW, NOW, NOW);
    }

    @AfterEach
    void clearActor() {
        ports.logout();
    }

    @Test
    void differentUsersCanInteractWithSamePostWhileSharedVisibilityLockIsHeld() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var lockAcquired = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try {
            var holder = executor.submit(() -> {
                new TransactionTemplate(transactionManager).execute(status -> {
                    posts.lockVisibleForInteraction(101);
                    lockAcquired.countDown();
                    try {
                        assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                    return null;
                });
                return null;
            });
            assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();

            var interaction = executor.submit(() -> {
                ports.as(22, Role.USER);
                try {
                    service.rate(101, 4);
                } finally {
                    ports.logout();
                }
                return null;
            });

            // A PESSIMISTIC_WRITE interaction lock would block this future until
            // release is counted down. PESSIMISTIC_READ must allow it to finish.
            interaction.get(2, TimeUnit.SECONDS);
            release.countDown();
            holder.get(5, TimeUnit.SECONDS);
            assertThat(db.queryForObject(
                "SELECT COUNT(*) FROM ratings WHERE post_id=101 AND user_id=22", Integer.class))
                .isEqualTo(1);
        } finally {
            release.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void postDeletionWaitsForInteractionTransactionToFinish() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var lockAcquired = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try {
            var holder = executor.submit(() -> {
                new TransactionTemplate(transactionManager).execute(status -> {
                    posts.lockVisibleForInteraction(101);
                    lockAcquired.countDown();
                    try {
                        assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                    return null;
                });
                return null;
            });
            assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();

            var deletion = executor.submit(() -> {
                ports.as(11, Role.USER);
                try {
                    postService.deleteOwn(101);
                } finally {
                    ports.logout();
                }
                return null;
            });
            assertThatThrownBy(() -> deletion.get(200, TimeUnit.MILLISECONDS))
                .isInstanceOf(TimeoutException.class);

            release.countDown();
            holder.get(5, TimeUnit.SECONDS);
            deletion.get(5, TimeUnit.SECONDS);
            assertThat(db.queryForObject("SELECT status FROM posts WHERE id=101", String.class))
                .isEqualTo("DELETED");
        } finally {
            release.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void sameTimestampPagesAndViewerSummaryTrackEditsAndUndo() throws Exception {
        ports.as(22, Role.USER);
        for (String content : java.util.List.of("第一", "第二", "第三")) {
            mvc.perform(post("/api/v1/posts/101/comments").contentType("application/json")
                .content("{\"content\":\"" + content + "\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.data.content").value(content));
        }
        mvc.perform(get("/api/v1/posts/101/comments?pageSize=2&page=1"))
            .andExpect(jsonPath("$.data.items[0].content").value("第三"))
            .andExpect(jsonPath("$.data.items[1].content").value("第二"));
        mvc.perform(get("/api/v1/posts/101/comments?pageSize=2&page=2"))
            .andExpect(jsonPath("$.data.items[0].content").value("第一"));
        campus.likePost(101, true);
        campus.likePost(101, true);
        for (int score : new int[]{5, 2, 2}) {
            mvc.perform(put("/api/v1/posts/101/rating").contentType("application/json")
                .content("{\"score\":" + score + "}")).andExpect(status().isOk());
        }
        var detail = postService.detail(101);
        assertThat(detail.interaction().myRating()).isEqualTo(2);
        assertThat(detail.rating().count()).isEqualTo(1);
        assertThat(detail.interaction().commentCount()).isEqualTo(3);
        assertThat(detail.interaction().likeCount()).isEqualTo(1);
        ports.as(33, Role.USER);
        assertThat(postService.detail(101).interaction().myRating()).isNull();
        ports.as(22, Role.USER);
        campus.likePost(101, false);
        assertThat(postService.detail(101).interaction().likeCount()).isZero();
    }

    @Test
    void ratingSubmissionUpdatesOneRowAndReturnsLatestAggregate() throws Exception {
        ports.as(22, Role.USER);
        mvc.perform(put("/api/v1/posts/101/rating").contentType("application/json").content("{\"score\":5}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.score").value(5))
            .andExpect(jsonPath("$.data.rating.average").value(5.0))
            .andExpect(jsonPath("$.data.rating.count").value(1));
        long originalId = db.queryForObject("SELECT id FROM ratings WHERE post_id=101 AND user_id=22", Long.class);

        mvc.perform(put("/api/v1/posts/101/rating").contentType("application/json").content("{\"score\":1}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.rating.average").value(1.0));
        ports.as(33, Role.USER);
        mvc.perform(put("/api/v1/posts/101/rating").contentType("application/json").content("{\"score\":4}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.rating.average").value(2.5))
            .andExpect(jsonPath("$.data.rating.count").value(2));

        assertThat(db.queryForObject("SELECT COUNT(*) FROM ratings WHERE post_id=101 AND user_id=22", Integer.class))
            .isEqualTo(1);
        assertThat(db.queryForObject("SELECT id FROM ratings WHERE post_id=101 AND user_id=22", Long.class))
            .isEqualTo(originalId);
        assertThat(service.summarize(java.util.Set.of(102L)).get(102L).average()).isNull();
        assertThat(service.summarize(java.util.Set.of(102L)).get(102L).count()).isZero();
    }

    @Test
    void rejectsMalformedScoresAndEnforcesActorPermissions() throws Exception {
        ports.as(22, Role.USER);
        for (String body : List.of("{\"score\":0}", "{\"score\":6}", "{\"score\":4.5}",
                "{\"score\":\"4\"}", "{\"score\":4,\"userId\":22}")) {
            mvc.perform(put("/api/v1/posts/101/rating").contentType("application/json").content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        ports.as(11, Role.USER);
        mvc.perform(put("/api/v1/posts/101/rating").contentType("application/json").content("{\"score\":4}"))
            .andExpect(status().isForbidden());
        ports.as(44, Role.ADMIN);
        mvc.perform(put("/api/v1/posts/101/rating").contentType("application/json").content("{\"score\":4}"))
            .andExpect(status().isForbidden());
        ports.logout();
        mvc.perform(put("/api/v1/posts/101/rating").contentType("application/json").content("{\"score\":4}"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void validatesAndPagesCommentsWithStableVisibilityRules() throws Exception {
        ports.as(22, Role.USER);
        mvc.perform(post("/api/v1/posts/101/comments").contentType("application/json").content("{\"content\":\" 😀 \"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.author.nickname").value("甲"))
            .andExpect(jsonPath("$.data.content").value("😀"));
        for (String body : List.of("{\"content\":\"  \\t\\n \"}",
                "{\"content\":\"" + "字".repeat(501) + "\"}")) {
            mvc.perform(post("/api/v1/posts/101/comments").contentType("application/json").content(body))
                .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/api/v1/posts/101/comments").contentType("application/json")
                .content("{\"content\":\"" + "😀".repeat(500) + "\"}"))
            .andExpect(status().isOk());

        db.update("INSERT INTO comments(post_id,user_id,content,status,created_at) VALUES "
            + "(101,22,'早','ACTIVE',?),(101,33,'隐藏','DELETED',?),(101,33,'中','ACTIVE',?),(101,22,'新','ACTIVE',?)",
            NOW, NOW, NOW, NOW);
        mvc.perform(get("/api/v1/posts/101/comments").param("page", "1").param("pageSize", "2"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(5))
            .andExpect(jsonPath("$.data.items.length()").value(2));
        mvc.perform(get("/api/v1/posts/101/comments").param("page", "0"))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/posts/101/comments").param("pageSize", "51"))
            .andExpect(status().isBadRequest());

        ports.as(11, Role.USER);
        mvc.perform(post("/api/v1/posts/101/comments").contentType("application/json").content("{\"content\":\"自评\"}"))
            .andExpect(status().isForbidden());
    }

    @Test
    void deletedPostsAndDisabledActorsCannotInteract() throws Exception {
        ports.as(22, Role.USER);
        db.update("UPDATE posts SET status='DELETED' WHERE id=101");
        mvc.perform(put("/api/v1/posts/101/rating").contentType("application/json").content("{\"score\":4}"))
            .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/posts/101/comments").contentType("application/json").content("{\"content\":\"评论\"}"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/posts/101/comments")).andExpect(status().isNotFound());

        db.update("UPDATE posts SET status='ACTIVE' WHERE id=101");
        db.update("UPDATE users SET status='DISABLED' WHERE id=22");
        mvc.perform(put("/api/v1/posts/101/rating").contentType("application/json").content("{\"score\":4}"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    @Transactional
    void disabledUserCleanupRemovesRatingsAndHidesCommentsInCallerTransaction() {
        db.update("INSERT INTO ratings(post_id,user_id,score,created_at,updated_at) VALUES (101,22,4,?,?)", NOW, NOW);
        db.update("INSERT INTO comments(post_id,user_id,content,status,created_at) VALUES "
            + "(101,22,'待隐藏','ACTIVE',?),(101,33,'保留','ACTIVE',?)", NOW, NOW);

        assertThat(service.cleanupDisabledUser(22)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM ratings WHERE user_id=22", Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT status FROM comments WHERE user_id=22", String.class)).isEqualTo("DELETED");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM comments WHERE user_id=33 AND status='ACTIVE'", Integer.class))
            .isEqualTo(1);
    }

    @Test
    void concurrentSubmissionsKeepUniqueRatingAndCorrectAggregate() throws Exception {
        int requests = 12;
        var executor = Executors.newFixedThreadPool(requests);
        var firstWave = new CountDownLatch(1);
        try {
            List<java.util.concurrent.Future<?>> sameUser = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                int score = i % 5 + 1;
                sameUser.add(executor.submit(() -> {
                    firstWave.await();
                    ports.as(22, Role.USER);
                    service.rate(101, score);
                    ports.logout();
                    return null;
                }));
            }
            firstWave.countDown();
            for (var future : sameUser) future.get(30, TimeUnit.SECONDS);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM ratings WHERE post_id=101 AND user_id=22", Integer.class))
                .isEqualTo(1);

            db.update("DELETE FROM ratings");
            db.update("DELETE FROM users WHERE id > 44");
            for (int id = 100; id < 100 + requests; id++) {
                db.update("INSERT INTO users(id,nickname,role,status) VALUES (?,?,'USER','ACTIVE')", id, "并发用户" + id);
            }
            var secondWave = new CountDownLatch(1);
            List<java.util.concurrent.Future<?>> manyUsers = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                int userId = 100 + i;
                manyUsers.add(executor.submit(() -> {
                    secondWave.await();
                    ports.as(userId, Role.USER);
                    service.rate(101, 3);
                    ports.logout();
                    return null;
                }));
            }
            secondWave.countDown();
            for (var future : manyUsers) future.get(30, TimeUnit.SECONDS);
            var summary = service.summarize(java.util.Set.of(101L)).get(101L);
            assertThat(summary.average()).isEqualByComparingTo("3.0");
            assertThat(summary.count()).isEqualTo(requests);
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void postLikesAreIdempotentAndWeeklyRankingUsesBeijingWeekBoundariesAndClampsPerUser() throws Exception {
        ports.as(22, Role.USER);
        mvc.perform(put("/api/v1/posts/101/like")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.active").value(true));
        mvc.perform(put("/api/v1/posts/101/like")).andExpect(status().isOk());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM post_likes WHERE post_id=101 AND user_id=22", Integer.class))
            .isEqualTo(1);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM post_like_events WHERE post_id=101 AND user_id=22", Integer.class))
            .isEqualTo(1);
        mvc.perform(delete("/api/v1/posts/101/like")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.active").value(false));
        mvc.perform(delete("/api/v1/posts/101/like")).andExpect(status().isOk());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM post_like_events WHERE post_id=101 AND user_id=22", Integer.class))
            .isEqualTo(2);

        ports.as(11, Role.USER);
        mvc.perform(put("/api/v1/posts/101/like")).andExpect(status().isForbidden());

        LocalDate weekStart = LocalDate.now(testClock.withZone(ZoneId.of("Asia/Shanghai")))
            .with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        Timestamp start = Timestamp.from(weekStart.atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant());
        Timestamp inside = Timestamp.from(weekStart.atTime(1, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant());
        Timestamp before = Timestamp.from(weekStart.minusDays(1).atTime(23, 59, 59, 999_999_000)
            .atZone(ZoneId.of("Asia/Shanghai")).toInstant());
        LocalDate previousWeek = weekStart.minusWeeks(1);
        Timestamp previousInside = Timestamp.from(previousWeek.atTime(1, 0)
            .atZone(ZoneId.of("Asia/Shanghai")).toInstant());
        db.update("INSERT INTO post_like_events(post_id,user_id,active,occurred_at) VALUES (101,22,TRUE,?)", inside);
        db.update("INSERT INTO post_rating_events(post_id,user_id,score,occurred_at) VALUES "
            + "(101,22,1,?),(101,33,5,?),(102,33,5,?),(101,22,5,?),(102,33,1,?)",
            before, before, previousInside, inside, inside);
        db.update("INSERT INTO comments(post_id,user_id,content,status,created_at) VALUES (101,22,'本周评论','ACTIVE',?)",
            inside);

        mvc.perform(get("/api/v1/rankings/posts/weekly"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.weekStart").value(weekStart.toString()))
            .andExpect(jsonPath("$.data.items[0].postId").value(101))
            .andExpect(jsonPath("$.data.items[0].score").value(2))
            .andExpect(jsonPath("$.data.items[1].postId").value(102))
            .andExpect(jsonPath("$.data.items[1].score").value(-2));

        campus.captureWeek(previousWeek);
        ports.setHiddenPosts(java.util.Set.of(102L));
        mvc.perform(get("/api/v1/rankings/posts/weekly/" + previousWeek))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.items[0].postId").value(101))
            .andExpect(jsonPath("$.data.items[0].rank").value(2));
    }

    @Test
    void campusSubmissionsStayPrivateUntilAdminApprovalAndOnlyRejectedItemsCanBeRevised() throws Exception {
        ports.as(22, Role.USER);
        mvc.perform(post("/api/v1/campus-entities").contentType("application/json")
                .content("{\"type\":\"DISH\",\"name\":\"云吞面\",\"campus\":\"南校区\","
                    + "\"cafeteria\":\"一食堂\",\"floor\":\"二楼\","
                    + "\"imageUrl\":\"/api/v1/media/1/content\",\"locationDescription\":\"靠窗档口\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PENDING"));
        long dishId = db.queryForObject("SELECT MAX(id) FROM campus_entities", Long.class);
        mvc.perform(post("/api/v1/campus-entities").contentType("application/json")
                .content("""
                    {"type":"DISH","name":" 云吞面 ","campus":"南校区","cafeteria":"一食堂",
                     "floor":"二楼","imageUrl":"/api/v1/media/1/content","locationDescription":"靠窗档口"}
                    """))
            .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/campus-entities").param("type", "DISH"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(put("/api/v1/campus-entities/" + dishId).contentType("application/json")
                .content("{\"type\":\"DISH\",\"name\":\"云吞面\",\"campus\":\"南校区\","
                    + "\"cafeteria\":\"一食堂\",\"floor\":\"二楼\","
                    + "\"imageUrl\":\"/api/v1/media/1/content\",\"locationDescription\":\"靠窗档口\"}"))
            .andExpect(status().isConflict());
        ports.as(33, Role.USER);
        mvc.perform(post("/api/v1/campus-entities").contentType("application/json")
                .content("{\"type\":\"DISH\",\"name\":\"另一份菜\",\"campus\":\"南校区\","
                    + "\"cafeteria\":\"一食堂\",\"floor\":\"二楼\","
                    + "\"imageUrl\":\"/api/v1/media/1/content\",\"locationDescription\":\"档口\"}"))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/campus-entities")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/campus-entities/" + dishId + "/review").contentType("application/json")
                .content("{\"decision\":\"APPROVE\"}"))
            .andExpect(status().isForbidden());

        ports.as(44, Role.ADMIN);
        mvc.perform(post("/api/v1/admin/campus-entities/" + dishId + "/review").contentType("application/json")
                .content("{\"decision\":\"REJECT\",\"reason\":\"请补充照片说明\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("REJECTED"));
        ports.as(22, Role.USER);
        mvc.perform(put("/api/v1/campus-entities/" + dishId).contentType("application/json")
                .content("{\"type\":\"DISH\",\"name\":\"云吞面\",\"campus\":\"南校区\","
                    + "\"cafeteria\":\"一食堂\",\"floor\":\"二楼\","
                    + "\"imageUrl\":\"/api/v1/media/1/content\",\"locationDescription\":\"靠窗档口\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PENDING"));
        mvc.perform(get("/api/v1/campus-entities").param("type", "DISH"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void campusRankingRequiresFiveRatersUsesContributionWeightsAndKeepsMonthlySnapshot() throws Exception {
        ports.as(22, Role.USER);
        mvc.perform(post("/api/v1/campus-entities").contentType("application/json")
                .content("{\"type\":\"DISH\",\"name\":\"豆花\",\"campus\":\"北校区\","
                    + "\"cafeteria\":\"二食堂\",\"floor\":\"一楼\","
                    + "\"imageUrl\":\"/api/v1/media/2/content\",\"locationDescription\":\"入口右侧\"}"))
            .andExpect(status().isOk());
        long entityId = db.queryForObject("SELECT MAX(id) FROM campus_entities", Long.class);
        ports.as(44, Role.ADMIN);
        mvc.perform(post("/api/v1/admin/campus-entities/" + entityId + "/review").contentType("application/json")
                .content("{\"decision\":\"APPROVE\"}"))
            .andExpect(status().isOk());

        ports.as(22, Role.USER);
        mvc.perform(post("/api/v1/campus-entities/" + entityId + "/comments").contentType("application/json")
                .content("{\"content\":\"  好吃  \"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.content").value("好吃"));
        long commentId = db.queryForObject("SELECT MAX(id) FROM campus_entity_comments", Long.class);
        ports.as(33, Role.USER);
        mvc.perform(delete("/api/v1/campus-entities/" + entityId + "/comments/" + commentId))
            .andExpect(status().isForbidden());
        ports.as(22, Role.USER);
        mvc.perform(delete("/api/v1/campus-entities/" + entityId + "/comments/" + commentId))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.deleted").value(true));
        mvc.perform(get("/api/v1/campus-entities/" + entityId + "/comments"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));

        long[] raters = {22, 33, 55, 66};
        for (long userId : raters) {
            ports.as(userId, Role.USER);
            mvc.perform(put("/api/v1/campus-entities/" + entityId + "/rating")
                    .contentType("application/json").content("{\"score\":5}"))
                .andExpect(status().isOk());
            if (userId == 22) {
                mvc.perform(put("/api/v1/campus-entities/" + entityId + "/rating")
                        .contentType("application/json").content("{\"score\":3}"))
                    .andExpect(status().isOk());
                mvc.perform(put("/api/v1/campus-entities/" + entityId + "/rating")
                        .contentType("application/json").content("{\"score\":5}"))
                    .andExpect(status().isOk());
            }
        }
        mvc.perform(get("/api/v1/rankings/campus").param("type", "DISH"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));

        ports.as(77, Role.USER);
        mvc.perform(put("/api/v1/campus-entities/" + entityId + "/rating")
                .contentType("application/json").content("{\"score\":5}"))
            .andExpect(status().isOk());
        ports.as(22, Role.USER);
        mvc.perform(put("/api/v1/campus-entities/" + entityId + "/like")).andExpect(status().isOk());
        ports.setAssociationAuthors(java.util.Map.of(entityId, java.util.Set.of(22L, 999L)));

        mvc.perform(get("/api/v1/rankings/campus").param("type", "DISH").param("direction", "RED"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.items[0].ratingCount").value(5))
            .andExpect(jsonPath("$.data.items[0].participantCount").value(5))
            .andExpect(jsonPath("$.data.items[0].contributionAverage").value(0.83));

        YearMonth previousMonth = YearMonth.now(testClock.withZone(ZoneId.of("Asia/Shanghai")));
        long secondDish = entityId + 1;
        db.update("""
            INSERT INTO campus_entities(id,type,name,campus,cafeteria,floor,image_url,location_description,
                status,submitted_by,created_at,updated_at)
            SELECT ?,'DISH','另一道菜',campus,cafeteria,floor,image_url,location_description,
                'APPROVED',submitted_by,created_at,updated_at FROM campus_entities WHERE id=?
            """, secondDish, entityId);
        db.update("""
            INSERT INTO campus_entity_ratings(entity_id,user_id,score,updated_at,month_start)
            SELECT ?,user_id,4,updated_at,month_start FROM campus_entity_ratings WHERE entity_id=?
            """, secondDish, entityId);
        mvc.perform(get("/api/v1/rankings/campus").param("type", "DISH").param("direction", "BLACK"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].entity.id").value(secondDish));
        ports.setAssociationAuthors(java.util.Map.of());
        mvc.perform(get("/api/v1/rankings/campus").param("type", "DISH"))
            .andExpect(jsonPath("$.data.items[0].contributionAverage").value(0.83));
        mvc.perform(delete("/api/v1/campus-entities/" + entityId + "/like")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/rankings/campus").param("type", "DISH"))
            .andExpect(jsonPath("$.data.items[0].contributionAverage").value(0.8));
        testClock.set(previousMonth.plusMonths(1).atDay(1).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant());
        campus.captureMonth(previousMonth);
        mvc.perform(get("/api/v1/rankings/campus").param("type", "DISH"))
            .andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get("/api/v1/campus-entities/" + entityId))
            .andExpect(jsonPath("$.data.rating.count").value(0))
            .andExpect(jsonPath("$.data.historicalRating.count").value(5));
        for (long userId : new long[]{22, 33, 55, 66, 77}) {
            ports.as(userId, Role.USER);
            campus.rateEntity(entityId, 1);
            campus.rateEntity(secondDish, 4);
        }
        mvc.perform(get("/api/v1/campus-entities/" + entityId).param("month", previousMonth.toString()))
            .andExpect(jsonPath("$.data.rating.average").value(5.0))
            .andExpect(jsonPath("$.data.historicalRating.average").value(3.0))
            .andExpect(jsonPath("$.data.historicalRating.count").value(10));
        mvc.perform(get("/api/v1/rankings/campus").param("type", "DISH"))
            .andExpect(jsonPath("$.data.items[0].entity.id").value(secondDish))
            .andExpect(jsonPath("$.data.items[0].rankChange").value(1));
        campus.captureMonth(previousMonth);
        mvc.perform(get("/api/v1/rankings/campus/history").param("type", "DISH")
                .param("month", previousMonth.toString()).param("direction", "RED"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(2))
            .andExpect(jsonPath("$.data.items[0].ratingCount").value(5))
            .andExpect(jsonPath("$.data.items[0].ratingAverage").value(5.0));
    }

    @Test
    void deletingPostCommentOnlyRemovesItsCurrentWeekContribution() throws Exception {
        ports.as(22, Role.USER);
        service.addComment(101, "同一人第一条");
        var second = service.addComment(101, "同一人第二条");
        String path = "/api/v1/posts/101/comments/";
        long firstId = db.queryForObject("SELECT MIN(id) FROM comments", Long.class);
        testClock.set(testClock.instant().plusSeconds(1));
        ports.as(33, Role.USER);
        mvc.perform(delete(path + firstId)).andExpect(status().isForbidden());
        ports.as(22, Role.USER);
        mvc.perform(delete(path + firstId)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/rankings/posts/weekly"))
            .andExpect(jsonPath("$.data.items[0].score").value(1));
        mvc.perform(delete(path + second.id())).andExpect(status().isOk());
        mvc.perform(delete(path + second.id())).andExpect(status().isOk());
        mvc.perform(get("/api/v1/rankings/posts/weekly"))
            .andExpect(jsonPath("$.data.items.length()").value(0));
        assertThat(db.queryForObject("SELECT COUNT(*) FROM comments WHERE deleted_at IS NOT NULL", Long.class))
            .isEqualTo(2L);
    }

    @Test
    void weekSnapshotFiltersBeforeLimitAndConcurrentCapturesKeepOnePeriod() throws Exception {
        LocalDate past = LocalDate.of(2026, 11, 30);
        Timestamp event = Timestamp.from(past.atTime(1, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant());
        for (int id = 200; id < 310; id++) {
            db.update("INSERT INTO posts(id,author_id,text,created_at,updated_at) VALUES (?,11,'候选动态',?,?)",
                id, NOW, NOW);
            db.update("INSERT INTO post_like_events(post_id,user_id,active,occurred_at) VALUES (?,22,TRUE,?)", id, event);
        }
        ports.setHiddenPosts(java.util.stream.LongStream.range(200, 300).boxed()
            .collect(java.util.stream.Collectors.toSet()));
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var first = executor.submit(() -> { start.await(); campus.captureWeek(past); return null; });
            var second = executor.submit(() -> { start.await(); campus.captureWeek(past); return null; });
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        assertThat(campus.weeklyRanking(past).items()).hasSize(10)
            .first().extracting(CampusModels.WeeklyItem::postId).isEqualTo(300L);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM weekly_post_ranking_periods", Integer.class)).isEqualTo(1);
    }

    private static String requiredEnv(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("需通过 M04 测试脚本提供独立 MySQL 8.4 环境变量：" + key);
        }
        return value;
    }
}
