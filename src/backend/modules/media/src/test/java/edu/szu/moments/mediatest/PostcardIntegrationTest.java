package edu.szu.moments.mediatest;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.szu.moments.media.postcard.PostcardProperties;
import edu.szu.moments.media.postcard.PostcardRepository;
import edu.szu.moments.media.search.LlmGatewayClient;
import edu.szu.moments.mediatest.TestMediaCollaboratorsConfig.MutableClock;
import edu.szu.moments.mediatest.TestMediaCollaboratorsConfig.TestCollaborators;
import edu.szu.moments.posts.PostModels.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(
    classes = TestMediaApplication.class,
    properties = "spring.main.allow-bean-definition-overriding=true"
)
@AutoConfigureMockMvc
class PostcardIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired TestCollaborators collaborators;
    @Autowired MutableClock clock;
    @Autowired LlmGatewayClient llmGatewayClient;
    @Autowired PostcardProperties postcardProperties;
    @Autowired PostcardRepository postcardRepository;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) throws IOException {
        String envUrl = System.getenv("M03_TEST_DB_URL");
        String url = (envUrl != null && !envUrl.isBlank())
            ? envUrl
            : "jdbc:h2:mem:m03_postcard_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        boolean isH2 = url.startsWith("jdbc:h2:");
        Path storeDir = Files.createTempDirectory("m03-postcard-store-");

        Path migrationDir = Files.createTempDirectory("m03-postcard-migrations-");
        copyMigration("/fixtures/users-and-dependencies.sql", migrationDir.resolve("V1__test_dependencies.sql"), isH2);
        copyMigration("/db/migration-candidates/m02/posts.sql", migrationDir.resolve("V2__posts.sql"), isH2);
        copyMigration("/db/migration-candidates/m03/media.sql", migrationDir.resolve("V3__media_under_test.sql"), isH2);
        copyMigration("/db/migration-candidates/m03/search_hot.sql", migrationDir.resolve("V4__search_hot.sql"), isH2);
        TestMigrations.copyPostcardFormal(migrationDir.resolve("V5__postcard.sql"), isH2);

        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> "sa");
        registry.add("spring.datasource.password", () -> "");
        registry.add("spring.flyway.locations", () -> "filesystem:" + migrationDir);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.open-in-view", () -> "false");
        registry.add("spring.jpa.properties.hibernate.jdbc.time_zone", () -> "UTC");
        registry.add("spring.jpa.properties.hibernate.type.preferred_instant_jdbc_type", () -> "TIMESTAMP");
        registry.add("moments.media.storage-dir", () -> storeDir.toString());
        registry.add("moments.media.cleanup-enabled", () -> "false");
        registry.add("moments.media.ffmpeg-path", () -> "nonexistent-ffmpeg");
        registry.add("moments.search.llm-enabled", () -> "true");
        registry.add("moments.search.llm-base-url", () -> "https://mock-llm.local/v1");
        registry.add("moments.search.llm-api-key", () -> "test-key");
        registry.add("moments.search.llm-timeout-ms", () -> "1000");
        registry.add("moments.postcard.background-images", () ->
            "/bg/szu-gate.jpg,/bg/szu-lake.jpg,/bg/szu-library.jpg");
        registry.add("moments.postcard.generation-timeout-ms", () -> "1000");
        registry.add("spring.main.banner-mode", () -> "off");
    }

    private static void copyMigration(String resource, Path target, boolean stripCollation) throws IOException {
        try (InputStream in = PostcardIntegrationTest.class.getResourceAsStream(resource)) {
            String sql = new String(Objects.requireNonNull(in, "Missing resource: " + resource).readAllBytes(), StandardCharsets.UTF_8);
            if (stripCollation) {
                sql = sql.replace("COLLATE=utf8mb4_0900_bin", "").replace("COLLATE utf8mb4_0900_bin", "");
            }
            Files.writeString(target, sql, StandardCharsets.UTF_8);
        }
        target.toFile().deleteOnExit();
        target.getParent().toFile().deleteOnExit();
    }

    @BeforeEach
    void resetState() {
        for (String table : List.of("memory_postcards", "appointments", "fixture_audit", "fixture_ratings", "media", "post_tags", "posts", "tags", "users")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("INSERT INTO users(id, nickname, role, status) VALUES (1,'陈同学','USER','ACTIVE'),(2,'林同学','USER','ACTIVE')");
        // 北京时间 2026-12-18 周五 18:00，上一自然周 12-01~12-07
        clock.set(Instant.parse("2026-12-18T10:00:00Z"));
        postcardProperties.setSourceSampleLimit(50);
        collaborators.as(1, Role.USER);
        llmGatewayClient.resetTransportToDefault();
        llmGatewayClient.resetQuotaCountersForTest();
    }

    @AfterEach
    void tearDown() {
        llmGatewayClient.resetTransportToDefault();
        collaborators.logout();
    }

    private long createPostInLastWeek(String text, String tagsJson) throws Exception {
        // 把时钟移到上一自然周内创建动态，再恢复
        Instant original = clock.instant();
        clock.set(Instant.parse("2026-12-10T10:00:00Z"));
        try {
            String body = mvc.perform(post("/api/v1/posts").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"text\":\"" + text + "\",\"tags\":" + tagsJson + "}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            return json.readTree(body).path("data").path("id").asLong();
        } finally {
            clock.set(original);
        }
    }

    @Test
    void generatesPostcardFromLastWeekPublicPostsOnly() throws Exception {
        createPostInLastWeek("周一在图书馆自习", "[\"图书馆\"]");
        createPostInLastWeek("周三操场看晚霞", "[\"晚霞\",\"操场\"]");
        createPostInLastWeek("周五食堂吃饭", "[\"食堂\"]");
        // 本周动态不应进入回顾
        mvc.perform(post("/api/v1/posts").contentType(MediaType.APPLICATION_JSON)
            .content("{\"text\":\"本周新动态\",\"tags\":[]}")).andExpect(status().isOk());

        llmGatewayClient.setTransportForTest((sys, user, timeout) -> {
            assertThat(sys).contains("不补写未发生的经历", "标题不超过12个字符");
            assertThat(user).contains("2026-12-07", "2026-12-13");
            return "{\"title\":\"晚霞与书页\",\"body\":\"这一周你在图书馆安静自习，也在操场看了一场很美的晚霞，还和朋友在食堂吃了饭。这些真实的片段，值得被好好收进这张校园明信片里。\"}";
        });

        String body = mvc.perform(get("/api/v1/postcards/latest"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.hasNew").value(true))
            .andExpect(jsonPath("$.data.postcard.postCount").value(3))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode card = json.readTree(body).path("data").path("postcard");
        assertThat(card.path("title").asText()).isEqualTo("晚霞与书页");
        assertThat(card.path("body").asText().codePointCount(0, card.path("body").asText().length()))
            .isBetween(60, 100);
        assertThat(card.path("weekStartDate").asText()).isEqualTo("2026-12-07");
        assertThat(card.path("weekEndDate").asText()).isEqualTo("2026-12-13");
        // 标签来自真实统计，最多 3 个，不含本周动态
        assertThat(card.path("topTags").size()).isLessThanOrEqualTo(3);
        assertThat(card.path("backgroundUrl").asText()).startsWith("/bg/szu-");

        // 幂等：再次请求不重复生成
        int before = (int) jdbc.queryForObject("SELECT COUNT(*) FROM memory_postcards", Integer.class);
        mvc.perform(get("/api/v1/postcards/latest")).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM memory_postcards", Integer.class)).isEqualTo(before);
    }

    @Test
    void noPostsLastWeekYieldsEmptyPostcardAndNoAutoPopup() throws Exception {
        llmGatewayClient.setTransportForTest((sys, user, timeout) -> {
            throw new AssertionError("无符合条件动态时不应调用模型");
        });
        String body = mvc.perform(get("/api/v1/postcards/latest"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode card = json.readTree(body).path("data").path("postcard");
        // 无符合条件的动态：不生成可展示内容，hasNew=false（postcard 为空/空态）
        assertThat(json.readTree(body).path("data").path("hasNew").asBoolean()).isFalse();
        assertThat(card.isMissingNode() || card.isNull()).isTrue();
    }

    @Test
    void modelFailureUsesFixedCopyStillReturningRealCounts() throws Exception {
        createPostInLastWeek("操场夜跑", "[\"夜跑\"]");
        llmGatewayClient.setTransportForTest((sys, user, timeout) -> {
            throw new TimeoutException("simulated");
        });
        String body = mvc.perform(get("/api/v1/postcards/latest"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode card = json.readTree(body).path("data").path("postcard");
        assertThat(card.path("postCount").asInt()).isEqualTo(1);
        String content = card.path("body").asText();
        assertThat(content).contains("1条动态");
        assertThat(content.codePointCount(0, content.length())).isBetween(60, 100);
        assertThat(content).doesNotContain("超时", "模型", "回退");
    }

    @Test
    void invalidModelOutputFallsBackToFixedCopy() throws Exception {
        createPostInLastWeek("图书馆占座", "[\"图书馆\"]");
        // 模型输出字数不足且含 Markdown，应被服务端校验拒绝并回退固定文案
        llmGatewayClient.setTransportForTest((sys, user, timeout) ->
            "{\"title\":\"这一周的校园回忆超长标题\",\"body\":\"太短```\"}");
        String body = mvc.perform(get("/api/v1/postcards/latest"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode card = json.readTree(body).path("data").path("postcard");
        assertThat(card.path("postCount").asInt()).isEqualTo(1);
        assertThat(card.path("title").asText()).isEqualTo("这一周的校园");
    }

    @Test
    void onlyOwnerCanReadOwnPostcard() throws Exception {
        createPostInLastWeek("我的动态", "[\"校园\"]");
        llmGatewayClient.setTransportForTest((sys, user, timeout) ->
            "{\"title\":\"我的校园周记\",\"body\":\"这一周你在校园留下一条真实动态，图书馆的灯和操场的风都记得，慢慢翻看时仍会觉得温暖而踏实。\"}");
        String body = mvc.perform(get("/api/v1/postcards/latest"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long cardId = json.readTree(body).path("data").path("postcard").path("id").asLong();

        // 换用户请求列表：只能看到自己的（空），不能读到他人明信片
        collaborators.as(2, Role.USER);
        mvc.perform(get("/api/v1/postcards"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(0));
        mvc.perform(post("/api/v1/postcards/" + cardId + "/read"))
            .andExpect(status().is4xxClientError());

        // 本人标记已读成功，且列表可见
        collaborators.as(1, Role.USER);
        mvc.perform(post("/api/v1/postcards/" + cardId + "/read"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.read").value(true));
        mvc.perform(get("/api/v1/postcards"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.items[0].read").value(true));
    }

    @Test
    void deletingSourcePostInvalidatesPostcard() throws Exception {
        long postId = createPostInLastWeek("将要删除的动态", "[\"校园\"]");
        llmGatewayClient.setTransportForTest((sys, user, timeout) ->
            "{\"title\":\"校园一周\",\"body\":\"这一周你在校园留下一条真实动态，图书馆的灯和操场的风都记得，慢慢翻看时仍会觉得温暖而踏实。\"}");
        mvc.perform(get("/api/v1/postcards/latest")).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM memory_postcards", String.class)).isEqualTo("READY");

        // 来源动态被删除后再次读取：明信片检测到来源失效，按真实数据（0条）重算为空，不再展示已删除内容
        // 直接置为 DELETED 模拟删除结果（删除接口的业务校验非本测试关注点）
        jdbc.update("UPDATE posts SET status = 'DELETED' WHERE id = ?", postId);
        mvc.perform(get("/api/v1/postcards"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(0));
        assertThat(jdbc.queryForObject("SELECT status FROM memory_postcards", String.class)).isEqualTo("EMPTY");
    }

    private long insertRawPost(long authorId, String text, String kind, Instant createdAt) {
        String sql = "INSERT INTO posts(author_id, text, status, kind, aid_status, created_at, updated_at) "
            + "VALUES (?, ?, 'ACTIVE', ?, NULL, ?, ?)";
        Timestamp ts = Timestamp.from(createdAt);
        jdbc.update(sql, authorId, text, kind, ts, ts);
        return jdbc.queryForObject("SELECT MAX(id) FROM posts WHERE author_id = ? AND text = ?", Long.class, authorId, text);
    }

    private void insertAppointment(long postId, Instant publishAt, String visibility) {
        jdbc.update("INSERT INTO appointments(post_id, publish_at, deadline, visibility_status) VALUES (?, ?, ?, ?)",
            postId, Timestamp.from(publishAt), Timestamp.from(publishAt.plus(Duration.ofDays(3))), visibility);
    }

    @Test
    void appointmentPostsAreAttributedByActualPublishTimeAndHiddenExcluded() throws Exception {
        // a: 上周之前创建，预约在上周实际公开 -> 应计入上周
        long scheduledLastWeek = insertRawPost(1, "上周公开的预约动态", "HELP_WANTED",
            Instant.parse("2026-12-01T02:00:00Z"));
        insertAppointment(scheduledLastWeek, Instant.parse("2026-12-10T02:00:00Z"), "PUBLIC");
        // b: 上周创建，但预约到本周才公开 -> 不计入上周
        long scheduledThisWeek = insertRawPost(1, "本周才公开的预约动态", "HELP_WANTED",
            Instant.parse("2026-12-10T02:00:00Z"));
        insertAppointment(scheduledThisWeek, Instant.parse("2026-12-16T02:00:00Z"), "PUBLIC");
        // c: 普通动态 -> 计入
        insertRawPost(1, "上周普通动态", "NORMAL", Instant.parse("2026-12-11T02:00:00Z"));
        // d: 预约被隐藏 -> 不计入
        long hidden = insertRawPost(1, "被隐藏的预约动态", "HELP_WANTED", Instant.parse("2026-12-10T02:00:00Z"));
        insertAppointment(hidden, Instant.parse("2026-12-10T03:00:00Z"), "HIDDEN");
        // e: 尚未到公开时间（SCHEDULED）-> 不计入
        long future = insertRawPost(1, "尚未公开的预约动态", "HELP_WANTED", Instant.parse("2026-12-10T02:00:00Z"));
        insertAppointment(future, Instant.parse("2026-12-20T02:00:00Z"), "SCHEDULED");

        String body = mvc.perform(get("/api/v1/postcards/latest"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.postcard.postCount").value(2))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode card = json.readTree(body).path("data").path("postcard");
        assertThat(card.path("body").asText()).contains("2条动态");
        // 只统计了 a 与 c，共 2 条（b 归属本周、d/e 不可见）
        assertThat(jdbc.queryForObject("SELECT source_post_ids FROM memory_postcards", String.class))
            .contains(String.valueOf(scheduledLastWeek)).contains(String.valueOf(scheduledLastWeek + 2))
            .doesNotContain(String.valueOf(scheduledThisWeek))
            .doesNotContain(String.valueOf(hidden))
            .doesNotContain(String.valueOf(future));
    }

    @Test
    void hidingAppointmentInvalidatesExistingPostcardUsingFullVisibilityRules() throws Exception {
        long postId = createPostInLastWeek("稍后被隐藏的预约动态", "[\"校园\"]");
        // 生成时先让它成为已公开预约动态
        insertAppointment(postId, Instant.parse("2026-12-10T02:00:00Z"), "PUBLIC");
        llmGatewayClient.setTransportForTest((sys, user, timeout) ->
            "{\"title\":\"校园一周\",\"body\":\"这一周你在校园留下一条真实动态，图书馆的灯和操场的风都记得，慢慢翻看时仍会觉得温暖而踏实。\"}");
        mvc.perform(get("/api/v1/postcards/latest"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.postcard.postCount").value(1));
        assertThat(jdbc.queryForObject("SELECT status FROM memory_postcards", String.class)).isEqualTo("READY");

        // 动态本身仍为 ACTIVE，但预约被改为 HIDDEN：完整公开可见性规则应判定来源失效并重算为空
        jdbc.update("UPDATE appointments SET visibility_status = 'HIDDEN' WHERE post_id = ?", postId);
        mvc.perform(get("/api/v1/postcards"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(0));
        assertThat(jdbc.queryForObject("SELECT status FROM memory_postcards", String.class)).isEqualTo("EMPTY");
    }

    @Test
    void postCountIsTrueDatabaseTotalNotSampleSize() throws Exception {
        postcardProperties.setSourceSampleLimit(2);
        for (int i = 1; i <= 5; i++) {
            createPostInLastWeek("上周动态" + i, i <= 4 ? "[\"图书馆\"]" : "[\"操场\"]");
        }
        llmGatewayClient.setTransportForTest((sys, user, timeout) -> {
            assertThat(user).contains("本人真实公开动态数量：5");
            return "{\"title\":\"晚霞与书页\",\"body\":\"这一周你在图书馆安静自习，也在操场看了一场很美的晚霞，还和朋友在食堂吃了饭。这些真实的片段，值得被好好收进这张校园明信片里。\"}";
        });
        String body = mvc.perform(get("/api/v1/postcards/latest"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.postcard.postCount").value(5))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode card = json.readTree(body).path("data").path("postcard");
        // 标签由数据库对全部 5 条动态聚合（而不是只对 2 条采样聚合）
        assertThat(card.path("topTags").size()).isEqualTo(2);
        assertThat(card.path("topTags").get(0).asText()).isEqualTo("图书馆");
        assertThat(card.path("topTags").get(1).asText()).isEqualTo("操场");
    }

    @Test
    void concurrentFirstReadClaimsSingleGenerationAndReturnsGeneratingStatus() throws Exception {
        createPostInLastWeek("并发首读动态", "[\"图书馆\"]");
        AtomicInteger modelCalls = new AtomicInteger();
        CountDownLatch modelEntered = new CountDownLatch(1);
        CountDownLatch releaseModel = new CountDownLatch(1);
        llmGatewayClient.setTransportForTest((sys, user, timeout) -> {
            modelCalls.incrementAndGet();
            modelEntered.countDown();
            assertThat(releaseModel.await(5, TimeUnit.SECONDS)).isTrue();
            return "{\"title\":\"校园一周\",\"body\":\"这一周你在校园留下一条真实动态，图书馆的灯和操场的风都记得，慢慢翻看时仍会觉得温暖而踏实。\"}";
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> first = pool.submit(() -> {
                collaborators.as(1, Role.USER);
                var resp = mvc.perform(get("/api/v1/postcards/latest")).andReturn().getResponse();
                return resp.getStatus() + "|" + resp.getContentAsString(StandardCharsets.UTF_8);
            });
            assertThat(modelEntered.await(3, TimeUnit.SECONDS)).isTrue();

            // 首个请求正在调用模型时，同一账号并发再读：应返回 200 生成中状态，不再调用模型、不冲突 409。
            Future<String> second = pool.submit(() -> {
                collaborators.as(1, Role.USER);
                var resp = mvc.perform(get("/api/v1/postcards/latest")).andReturn().getResponse();
                return resp.getStatus() + "|" + resp.getContentAsString(StandardCharsets.UTF_8);
            });
            String secondResult = second.get(3, TimeUnit.SECONDS);
            assertThat(secondResult).startsWith("200|");
            JsonNode secondData = json.readTree(secondResult.substring(secondResult.indexOf('|') + 1)).path("data");
            assertThat(secondData.path("generating").asBoolean()).isTrue();
            assertThat(secondData.path("hasNew").asBoolean()).isFalse();
            assertThat(secondData.path("postcard").isNull() || secondData.path("postcard").isMissingNode()).isTrue();
            assertThat(modelCalls.get()).isEqualTo(1);

            releaseModel.countDown();
            String firstResult = first.get(3, TimeUnit.SECONDS);
            assertThat(firstResult).startsWith("200|");
            assertThat(modelCalls.get()).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM memory_postcards", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT status FROM memory_postcards", String.class)).isEqualTo("READY");

            // 生成完成后再次读取：返回已有结果，不重新生成
            mvc.perform(get("/api/v1/postcards/latest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasNew").value(true))
                .andExpect(jsonPath("$.data.generating").value(false))
                .andExpect(jsonPath("$.data.postcard.postCount").value(1));
            assertThat(modelCalls.get()).isEqualTo(1);
        } finally {
            releaseModel.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void nextWeekWithoutPostsDoesNotPromptOldUnreadPostcard() throws Exception {
        createPostInLastWeek("上周动态", "[\"图书馆\"]");
        llmGatewayClient.setTransportForTest((sys, user, timeout) ->
            "{\"title\":\"校园一周\",\"body\":\"这一周你在校园留下一条真实动态，图书馆的灯和操场的风都记得，慢慢翻看时仍会觉得温暖而踏实。\"}");
        mvc.perform(get("/api/v1/postcards/latest"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.hasNew").value(true))
            .andExpect(jsonPath("$.data.postcard.weekStartDate").value("2026-12-07"));

        // 不标记已读，跨到下一周：本周回顾周期（12-14~12-20）无动态，不应拿更早的未读卡提醒
        clock.set(Instant.parse("2026-12-25T10:00:00Z"));
        String body = mvc.perform(get("/api/v1/postcards/latest"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode data = json.readTree(body).path("data");
        assertThat(data.path("hasNew").asBoolean()).isFalse();
        assertThat(data.path("postcard").isNull() || data.path("postcard").isMissingNode()).isTrue();
        assertThat(data.path("generating").asBoolean()).isFalse();

        // 旧卡仍保留在历史列表，且仍是未读
        mvc.perform(get("/api/v1/postcards"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.items[0].weekStartDate").value("2026-12-07"))
            .andExpect(jsonPath("$.data.items[0].read").value(false));
    }

    @Test
    void staleGeneratingHistoricalPostcardIsReclaimedOnList() throws Exception {
        createPostInLastWeek("历史周的动态", "[\"图书馆\"]");
        llmGatewayClient.setTransportForTest((sys, user, timeout) ->
            "{\"title\":\"校园一周\",\"body\":\"这一周你在校园留下一条真实动态，图书馆的灯和操场的风都记得，慢慢翻看时仍会觉得温暖而踏实。\"}");
        mvc.perform(get("/api/v1/postcards/latest")).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM memory_postcards", String.class)).isEqualTo("READY");

        // 模拟删除钩子、生成异常或并发名额不足遗留的超时 GENERATING，并跨到下一周使其成为历史卡
        jdbc.update("UPDATE memory_postcards SET status = 'GENERATING', source_post_ids = NULL, updated_at = ?",
            Timestamp.from(Instant.parse("2026-12-01T00:00:00Z")));
        clock.set(Instant.parse("2026-12-25T10:00:00Z"));

        // 历史周次卡片不能永久卡在 GENERATING 而从列表消失：原子接管后按真实数据重算恢复
        mvc.perform(get("/api/v1/postcards"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.items[0].weekStartDate").value("2026-12-07"));
        assertThat(jdbc.queryForObject("SELECT status FROM memory_postcards WHERE week_start = ?",
            String.class, java.sql.Date.valueOf("2026-12-07"))).isEqualTo("READY");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM memory_postcards WHERE status = 'GENERATING'",
            Integer.class)).isZero();
    }

    @Test
    void regenerationKeepsReadStateAndDoesNotPopupAgain() throws Exception {
        long deleted = createPostInLastWeek("稍后删除的动态", "[\"校园\"]");
        createPostInLastWeek("保留的动态", "[\"校园\"]");
        llmGatewayClient.setTransportForTest((sys, user, timeout) ->
            "{\"title\":\"校园一周\",\"body\":\"这一周你在校园留下一条真实动态，图书馆的灯和操场的风都记得，慢慢翻看时仍会觉得温暖而踏实。\"}");
        String body = mvc.perform(get("/api/v1/postcards/latest"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.postcard.postCount").value(2))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long cardId = json.readTree(body).path("data").path("postcard").path("id").asLong();
        mvc.perform(post("/api/v1/postcards/" + cardId + "/read")).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT read_at FROM memory_postcards WHERE id = ?", Timestamp.class, cardId))
            .isNotNull();

        // 来源失效触发重算：真实数量变了，但已关闭的明信片不能再次弹窗提醒
        jdbc.update("UPDATE posts SET status = 'DELETED' WHERE id = ?", deleted);
        String again = mvc.perform(get("/api/v1/postcards/latest"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.hasNew").value(false))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode card = json.readTree(again).path("data").path("postcard");
        assertThat(card.path("postCount").asInt()).isEqualTo(1);
        assertThat(card.path("read").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM memory_postcards", String.class)).isEqualTo("READY");
    }

    @Test
    void servesBundledBackgroundImagesFromClasspathRoute() throws Exception {
        mvc.perform(get("/api/v1/media/postcard-background/cover").param("name", "szu-library.jpg"))
            .andExpect(status().isOk())
            .andExpect(content().contentType(MediaType.IMAGE_JPEG));
        mvc.perform(get("/api/v1/media/postcard-background/cover").param("name", "../secret.jpg"))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/media/postcard-background/cover").param("name", "missing.jpg"))
            .andExpect(status().isNotFound());
    }
}
