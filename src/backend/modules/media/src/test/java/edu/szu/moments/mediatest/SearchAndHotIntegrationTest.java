package edu.szu.moments.mediatest;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import edu.szu.moments.media.*;
import edu.szu.moments.media.search.*;
import edu.szu.moments.media.search.SearchModels.CampusEntityItem;
import edu.szu.moments.media.search.SearchModels.PostWritingStyle;
import edu.szu.moments.media.search.SearchModels.TargetType;
import edu.szu.moments.mediatest.TestMediaCollaboratorsConfig.MutableClock;
import edu.szu.moments.mediatest.TestMediaCollaboratorsConfig.TestCollaborators;
import edu.szu.moments.posts.PostModels.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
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
@Import(SearchAndHotIntegrationTest.SearchTestStubsConfig.class)
@AutoConfigureMockMvc
class SearchAndHotIntegrationTest {
    private static Path tempStorageDir;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired TestCollaborators collaborators;
    @Autowired MutableClock clock;
    @Autowired MediaRepository mediaRepository;
    @Autowired LlmGatewayClient llmGatewayClient;
    @Autowired SearchProperties searchProperties;
    @Autowired SuggestionMediaProperties suggestionMediaProperties;

    @TestConfiguration(proxyBeanMethods = false)
    static class SearchTestStubsConfig {
        @Bean
        @Primary
        CampusEntityCatalogPort testCampusEntityCatalogPort() {
            return () -> List.of(
                new CampusEntityItem(
                    TargetType.DISH,
                    201L,
                    "黄焖鸡米饭",
                    "南区二楼食堂 3 号窗口",
                    List.of("黄焖鸡", "二楼三号窗", "微辣"),
                    null
                ),
                new CampusEntityItem(
                    TargetType.TEACHER,
                    305L,
                    "张老师",
                    "计算机与软件学院 · 软件工程",
                    List.of("张教授", "软件工程", "张老师"),
                    null
                )
            );
        }

        @Bean
        @Primary
        SearchSensitiveWordPort testSearchSensitiveWordPort() {
            return text -> text != null && (text.contains("违禁词") || text.contains("代写"));
        }
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) throws IOException {
        tempStorageDir = Files.createTempDirectory("m03-search-store-");
        tempStorageDir.toFile().deleteOnExit();

        String envUrl = System.getenv("M03_TEST_DB_URL");
        String url = (envUrl != null && !envUrl.isBlank())
            ? envUrl
            : "jdbc:h2:mem:m03_search_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        boolean isH2 = url.startsWith("jdbc:h2:");

        Path migrationDir = Files.createTempDirectory("m03-search-migrations-");
        copyMigration("/fixtures/users-and-dependencies.sql", migrationDir.resolve("V1__test_dependencies.sql"), isH2);
        copyMigration("/db/migration-candidates/m02/posts.sql", migrationDir.resolve("V2__posts.sql"), isH2);
        copyMigration("/db/migration-candidates/m03/media.sql", migrationDir.resolve("V3__media_under_test.sql"), isH2);
        copyMigration("/db/migration-candidates/m03/search_hot.sql", migrationDir.resolve("V4__search_hot.sql"), isH2);
        TestMigrations.copyPostcardFormal(migrationDir.resolve("V5__postcard.sql"), isH2);

        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> Objects.requireNonNullElse(System.getenv("M03_TEST_DB_USER"), "sa"));
        registry.add("spring.datasource.password", () -> Objects.requireNonNullElse(System.getenv("M03_TEST_DB_PASSWORD"), ""));
        registry.add("spring.flyway.locations", () -> "filesystem:" + migrationDir);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.open-in-view", () -> "false");
        registry.add("spring.jpa.properties.hibernate.jdbc.time_zone", () -> "UTC");
        registry.add("spring.jpa.properties.hibernate.type.preferred_instant_jdbc_type", () -> "TIMESTAMP");
        registry.add("moments.media.storage-dir", () -> tempStorageDir.toString());
        registry.add("moments.media.cleanup-enabled", () -> "false");
        registry.add("moments.media.ffmpeg-path", () -> "nonexistent-ffmpeg-in-search-test");
        registry.add("moments.search.llm-enabled", () -> "true");
        registry.add("moments.search.llm-base-url", () -> "https://mock-llm.local/v1");
        registry.add("moments.search.llm-api-key", () -> "test-key-never-exposed");
        registry.add("moments.search.llm-timeout-ms", () -> "1000");
        registry.add("moments.search.llm-daily-global-quota", () -> "50");
        registry.add("moments.search.llm-daily-user-quota", () -> "10");
        registry.add("moments.search.hot-window-days", () -> "7");
        registry.add("moments.search.hot-top-limit", () -> "10");
        registry.add("spring.main.allow-bean-definition-overriding", () -> "true");
        registry.add("spring.main.banner-mode", () -> "off");
    }

    private static void copyMigration(String resource, Path target, boolean stripMySqlCollationForH2) throws IOException {
        try (InputStream in = SearchAndHotIntegrationTest.class.getResourceAsStream(resource)) {
            String sql = new String(Objects.requireNonNull(in, "Missing resource: " + resource).readAllBytes(), StandardCharsets.UTF_8);
            if (stripMySqlCollationForH2) {
                sql = sql.replace("COLLATE=utf8mb4_0900_bin", "")
                         .replace("COLLATE utf8mb4_0900_bin", "");
            }
            Files.writeString(target, sql, StandardCharsets.UTF_8);
        }
        target.toFile().deleteOnExit();
        target.getParent().toFile().deleteOnExit();
    }

    @BeforeEach
    void resetState() throws IOException {
        for (String table : List.of(
                "search_hot_blocked_terms",
                "search_hot_records",
                "appointments",
                "fixture_audit",
                "fixture_ratings",
                "media",
                "post_tags",
                "posts",
                "tags",
                "memory_postcards",
                "users")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update(
            "INSERT INTO users(id, nickname, role, status) VALUES " +
            "(1, '陈同学', 'USER', 'ACTIVE'), " +
            "(2, '林同学', 'USER', 'ACTIVE'), " +
            "(3, '已禁用用户', 'USER', 'DISABLED'), " +
            "(9, '测试管理员', 'ADMIN', 'ACTIVE')"
        );
        if (Files.exists(tempStorageDir)) {
            try (Stream<Path> walk = Files.walk(tempStorageDir)) {
                walk.sorted((a, b) -> b.compareTo(a))
                    .filter(p -> !p.equals(tempStorageDir))
                    .forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (IOException ignored) {}
                    });
            }
        }
        clock.set(Instant.parse("2026-12-08T10:00:00Z"));
        collaborators.as(1, Role.USER);
        llmGatewayClient.resetTransportToDefault();
        llmGatewayClient.resetQuotaCountersForTest();
        searchProperties.setLlmEnabled(true);
        searchProperties.setLlmBaseUrl("https://mock-llm.local/v1");
        searchProperties.setLlmDailyGlobalQuota(50);
        searchProperties.setLlmDailyUserQuota(10);
        suggestionMediaProperties.setTotalTimeoutMs(15000L);
    }

    @AfterEach
    void tearDown() {
        llmGatewayClient.resetTransportToDefault();
        collaborators.logout();
    }

    private static byte[] boxBytes(String type, byte[] payload) {
        ByteBuffer buf = ByteBuffer.allocate(8 + payload.length).order(ByteOrder.BIG_ENDIAN);
        buf.putInt(8 + payload.length);
        buf.put(type.getBytes(StandardCharsets.US_ASCII));
        buf.put(payload);
        return buf.array();
    }

    private static byte[] buildMp4(int timescale, int durationUnits, int width, int height) {
        byte[] ftyp = boxBytes("ftyp", "isom\0\0\2\0isomiso2".getBytes(StandardCharsets.US_ASCII));
        ByteBuffer mvhd = ByteBuffer.allocate(100).order(ByteOrder.BIG_ENDIAN);
        mvhd.putInt(0);
        mvhd.putInt(0);
        mvhd.putInt(0);
        mvhd.putInt(timescale);
        mvhd.putInt(durationUnits);
        byte[] mvhdBox = boxBytes("mvhd", mvhd.array());

        ByteBuffer tkhd = ByteBuffer.allocate(84).order(ByteOrder.BIG_ENDIAN);
        tkhd.putInt(0);
        tkhd.putInt(76, width << 16);
        tkhd.putInt(80, height << 16);
        byte[] tkhdBox = boxBytes("tkhd", tkhd.array());
        byte[] trakBox = boxBytes("trak", tkhdBox);

        byte[] moovPayload = new byte[mvhdBox.length + trakBox.length];
        System.arraycopy(mvhdBox, 0, moovPayload, 0, mvhdBox.length);
        System.arraycopy(trakBox, 0, moovPayload, mvhdBox.length, trakBox.length);
        byte[] moov = boxBytes("moov", moovPayload);
        byte[] mdat = boxBytes("mdat", new byte[256]);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(ftyp);
        out.writeBytes(moov);
        out.writeBytes(mdat);
        return out.toByteArray();
    }

    private long uploadVideo(String name, int timescale, int durationUnits, int width, int height) throws Exception {
        byte[] bytes = buildMp4(timescale, durationUnits, width, height);
        String body = mvc.perform(multipart("/api/v1/media")
                .file(new MockMultipartFile("file", name, "video/mp4", bytes)))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return json.readTree(body).path("data").path("mediaId").asLong();
    }

    private long createPost(String payloadJson) throws Exception {
        String body = mvc.perform(post("/api/v1/posts").contentType(MediaType.APPLICATION_JSON).content(payloadJson))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return json.readTree(body).path("data").path("id").asLong();
    }

    @Test
    void providesVideoCoverUrlAndDurationWithoutDownloadingFullVideo() throws Exception {
        long activeVideoId = uploadVideo("sunset.mp4", 1000, 12500, 1920, 1080);
        long pendingVideoId = uploadVideo("pending.mp4", 1000, 5000, 1280, 720);
        long postId = createPost("{\"text\":\"南区操场晚霞实拍\",\"tags\":[\"校园\"],\"mediaIds\":[" + activeVideoId + "]}");
        assertThat(postId).isPositive();

        collaborators.logout();
        // 1. 视频封面可直接获取且为缓存生成的 image/jpeg，无需下载完整 MP4
        byte[] coverBytes = mvc.perform(get("/api/v1/media/" + activeVideoId + "/cover"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "image/jpeg"))
            .andReturn().getResponse().getContentAsByteArray();
        assertThat(coverBytes.length).isGreaterThan(500);
        assertThat(coverBytes[0]).isEqualTo((byte) 0xFF);
        assertThat(coverBytes[1]).isEqualTo((byte) 0xD8);

        // 2. 批量摘要返回 coverUrl 与 durationSeconds=12.5，未绑定 PENDING 视频被严格过滤
        mvc.perform(get("/api/v1/media/summaries")
                .param("ids", activeVideoId + "," + pendingVideoId + ",999999"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(1))
            .andExpect(jsonPath("$.data[0].id").value(activeVideoId))
            .andExpect(jsonPath("$.data[0].type").value("VIDEO"))
            .andExpect(jsonPath("$.data[0].coverUrl").value("/api/v1/media/" + activeVideoId + "/cover"))
            .andExpect(jsonPath("$.data[0].durationSeconds").value(12.5))
            .andExpect(jsonPath("$.data[0].width").value(1920))
            .andExpect(jsonPath("$.data[0].height").value(1080));

        // 3. 删除动态后封面与摘要均不再泄露
        collaborators.as(1, Role.USER);
        mvc.perform(delete("/api/v1/posts/" + postId)).andExpect(status().isOk());
        collaborators.logout();
        mvc.perform(get("/api/v1/media/" + activeVideoId + "/cover")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/media/summaries").param("ids", String.valueOf(activeVideoId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void executesNaturalSearchViaLlmAndEnforcesVisibilityAndEmptyGuidance() throws Exception {
        long videoId = uploadVideo("evening.mp4", 1000, 15000, 1280, 720);
        long visiblePostId = createPost("{\"text\":\"今天操场晚霞太美了，大家快看\",\"tags\":[\"校园\"],\"mediaIds\":[" + videoId + "]}");
        long deletedPostId = createPost("{\"text\":\"晚霞草稿（已删除不可搜）\",\"tags\":[\"校园\"]}");
        mvc.perform(delete("/api/v1/posts/" + deletedPostId)).andExpect(status().isOk());

        // 插入一条归属已禁用用户的动态，验证 M02 publicList 同样不会泄露给自然语言搜索
        jdbc.update(
            "INSERT INTO posts(id, author_id, text, status, created_at, updated_at) VALUES (?, ?, ?, 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
            8888L, 3L, "晚霞禁用用户动态（不应出现）"
        );

        llmGatewayClient.setTransportForTest((sys, user, timeout) -> """
            {
              "keyword": "晚霞",
              "tag": "校园",
              "dateFrom": "2026-12-08",
              "dateTo": "2026-12-08",
              "contentType": "VIDEO",
              "targetTypes": ["POST"],
              "hotTerm": "校园晚霞",
              "intentSummary": "检索今天带#校园标签的晚霞视频动态"
            }
            """);

        mvc.perform(post("/api/v1/search/natural")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":\"帮我找一下今天操场晚霞的短视频能不能看到\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("OK"))
            .andExpect(jsonPath("$.data.engineMode").value("LLM"))
            .andExpect(jsonPath("$.data.empty").value(false))
            .andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.items[0].targetType").value("POST"))
            .andExpect(jsonPath("$.data.items[0].targetId").value(visiblePostId))
            .andExpect(jsonPath("$.data.items[0].coverUrl").value("/api/v1/media/" + videoId + "/cover"))
            .andExpect(jsonPath("$.data.items[0].durationSeconds").value(15.0))
            .andExpect(jsonPath("$.data.items[0].openPath").value("/pages/post/detail?id=" + visiblePostId))
            .andExpect(jsonPath("$.data.items[0].matchReason").value(org.hamcrest.Matchers.containsString("晚霞")));

        // 无匹配结果时返回明确提示且不进入热搜
        llmGatewayClient.setTransportForTest((sys, user, timeout) ->
            "{\"keyword\":\"完全不存在外星飞船\",\"contentType\":\"ALL\",\"targetTypes\":[\"POST\"],\"hotTerm\":\"外星飞船\",\"intentSummary\":\"检索外星飞船\"}"
        );
        mvc.perform(get("/api/v1/search/natural").param("q", "有没有外星飞船"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("EMPTY"))
            .andExpect(jsonPath("$.data.empty").value(true))
            .andExpect(jsonPath("$.data.items.length()").value(0))
            .andExpect(jsonPath("$.data.emptyMessage").isNotEmpty());

        mvc.perform(get("/api/v1/search/hot"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.items[0].term").value("校园晚霞"));
    }

    @Test
    void fallsBackToKeywordSearchOnTimeoutAndQuotaExhaustion() throws Exception {
        long postId = createPost("{\"text\":\"南区食堂黄焖鸡味道真不错\"}");
        assertThat(postId).isPositive();

        // 1. 模拟模型超时异常 -> 自动降级普通关键词检索并返回真实结果（且不暴露 Java 异常类名或内部堆栈）
        llmGatewayClient.setTransportForTest((sys, user, timeout) -> {
            throw new TimeoutException("mock timeout");
        });
        String timeoutBody = mvc.perform(post("/api/v1/search/natural")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":\"帮我找一下黄焖鸡的动态\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("TIMEOUT_FALLBACK"))
            .andExpect(jsonPath("$.data.engineMode").value("FALLBACK_KEYWORD"))
            .andExpect(jsonPath("$.data.fallbackReason").value(org.hamcrest.Matchers.containsString("超时")))
            .andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.items[0].targetId").value(postId))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(timeoutBody).doesNotContain("TimeoutException").doesNotContain("Exception");

        // 2. 模拟单用户每日额度限制（quota=1）：第1次走 LLM，第2次自动回退普通检索不阻塞
        searchProperties.setLlmDailyUserQuota(1);
        llmGatewayClient.resetQuotaCountersForTest();
        AtomicInteger callCount = new AtomicInteger(0);
        llmGatewayClient.setTransportForTest((sys, user, timeout) -> {
            callCount.incrementAndGet();
            return "{\"keyword\":\"黄焖鸡\",\"contentType\":\"ALL\",\"targetTypes\":[\"POST\"],\"hotTerm\":\"黄焖鸡\",\"intentSummary\":\"检索黄焖鸡\"}";
        });

        mvc.perform(get("/api/v1/search/natural").param("q", "黄焖鸡"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("OK"))
            .andExpect(jsonPath("$.data.engineMode").value("LLM"));

        mvc.perform(get("/api/v1/search/natural").param("q", "黄焖鸡"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("DEGRADED_FALLBACK"))
            .andExpect(jsonPath("$.data.engineMode").value("FALLBACK_KEYWORD"))
            .andExpect(jsonPath("$.data.fallbackReason").value(org.hamcrest.Matchers.containsString("额度")));

        assertThat(callCount.get()).isEqualTo(1);
    }

    @Test
    void keywordModeSkipsModelAndKeepsUserFacingSummaryShort() throws Exception {
        createPost("{\"text\":\"南区食堂黄焖鸡味道真不错\"}");
        AtomicInteger modelCalls = new AtomicInteger(0);
        llmGatewayClient.setTransportForTest((sys, user, timeout) -> {
            modelCalls.incrementAndGet();
            return "{\"keyword\":\"黄焖鸡\",\"intentSummary\":\"模型推理过程不应展示\"}";
        });

        String response = mvc.perform(post("/api/v1/search/natural")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":\"黄焖鸡\",\"mode\":\"KEYWORD\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("OK"))
            .andExpect(jsonPath("$.data.engineMode").value("KEYWORD"))
            .andExpect(jsonPath("$.data.items.length()").value(1))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(modelCalls.get()).isZero();
        String summary = json.readTree(response).path("data").path("parsedIntent").path("intentSummary").asText();
        assertThat(summary.codePointCount(0, summary.length())).isLessThanOrEqualTo(80);
        assertThat(summary).doesNotContain("模型", "检索", "回退");
    }

    @Test
    void displayTextUsesFixedUserFacingCopyWithoutInternalDetails() throws Exception {
        // 有结果：固定“为你找到与X相关的动态。”，≤40字符，不含引擎/降级/提示词等内部信息
        createPost("{\"text\":\"南区操场晚霞实拍\"}");
        llmGatewayClient.setTransportForTest((sys, user, timeout) ->
            "{\"keyword\":\"晚霞\",\"contentType\":\"ALL\",\"targetTypes\":[\"POST\"],"
                + "\"hotTerm\":\"晚霞\",\"intentSummary\":\"调用模型检索后发现回退原因：fallback\"}");
        String hit = mvc.perform(post("/api/v1/search/natural")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":\"晚霞\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("OK"))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode data = json.readTree(hit).path("data");
        String display = data.path("displayText").asText();
        assertThat(display).startsWith("为你找到与").endsWith("相关的动态。");
        assertThat(display.codePointCount(0, display.length())).isLessThanOrEqualTo(40);
        assertThat(display).doesNotContain("检索", "模型", "回退", "fallback", "引擎", "提示词");
        // 兼容字段 intentSummary 与 displayText 同步，不暴露旧 80 字过程文案
        assertThat(data.path("parsedIntent").path("intentSummary").asText()).isEqualTo(display);

        // 无结果：统一固定文案
        llmGatewayClient.setTransportForTest((sys, user, timeout) ->
            "{\"keyword\":\"不存在的宇宙飞船XYZ\",\"contentType\":\"ALL\",\"targetTypes\":[\"POST\"],\"hotTerm\":\"飞船\"}");
        mvc.perform(post("/api/v1/search/natural")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":\"不存在的宇宙飞船XYZ\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.empty").value(true))
            .andExpect(jsonPath("$.data.displayText").value("暂时没找到相关内容，换个关键词试试。"))
            .andExpect(jsonPath("$.data.emptyMessage").value("暂时没找到相关内容，换个关键词试试。"));

        // 模型超时：介绍生成失败仍返回真实结果，展示文案不暴露超时细节
        createPost("{\"text\":\"图书馆座位很难找\"}");
        llmGatewayClient.setTransportForTest((sys, user, timeout) -> {
            throw new TimeoutException("simulated timeout");
        });
        String degraded = mvc.perform(post("/api/v1/search/natural")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":\"图书馆\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(1))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String timeoutDisplay = json.readTree(degraded).path("data").path("displayText").asText();
        assertThat(timeoutDisplay.codePointCount(0, timeoutDisplay.length())).isLessThanOrEqualTo(40);
        assertThat(timeoutDisplay).doesNotContain("超时", "回退", "模型", "失败");
    }

    @Test
    void enforcesHotSearchNaturalWeekDedupPrivacySensitiveMeaninglessFilterAndBlock() throws Exception {
        createPost("{\"text\":\"图书馆今天晚霞好美\"}");
        createPost("{\"text\":\"有人需要违禁词吗\"}");
        createPost("{\"text\":\"今天去了操场夜跑打卡\"}");
        createPost("{\"text\":\"联系方式13800138000或者test@szu.edu.cn\"}");
        createPost("{\"text\":\"哈哈哈太开心了\"}");

        searchProperties.setLlmEnabled(false); // 专注验证规则解析 + 自然周热搜统计逻辑

        // 1. 用户1同一自然周内（周二 2026-12-08 与周五 2026-12-11）多次搜"晚霞"，全周仅计 1 次热度
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/api/v1/search/natural").param("q", "晚霞")).andExpect(status().isOk());
        }
        clock.advance(Duration.ofDays(3)); // 推进到周五 2026-12-11（仍在同一个自然周 2026-12-07 ~ 2026-12-13）
        mvc.perform(get("/api/v1/search/natural").param("q", "晚霞")).andExpect(status().isOk());

        // 2. 用户2再搜一次"晚霞" -> 热度增至 2；搜手机号/邮箱/敏感词/无意义词 -> 用户可正常搜到，但均不得进入公开热搜榜
        collaborators.as(2, Role.USER);
        mvc.perform(get("/api/v1/search/natural").param("q", "  晚霞  ")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/search/natural").param("q", "违禁词")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/search/natural").param("q", "13800138000"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(1));
        mvc.perform(get("/api/v1/search/natural").param("q", "test@szu.edu.cn"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(1));
        mvc.perform(get("/api/v1/search/natural").param("q", "哈哈哈")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/search/natural").param("q", "操场夜跑")).andExpect(status().isOk());

        // 3. 验证自然周榜单（2026-12-07 ~ 2026-12-13）："晚霞"=2，"操场夜跑"=1，不含手机号/邮箱/敏感词/无意义词
        String hotBody = mvc.perform(get("/api/v1/search/hot"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.windowStartDate").value("2026-12-07"))
            .andExpect(jsonPath("$.data.windowEndDate").value("2026-12-13"))
            .andExpect(jsonPath("$.data.items.length()").value(2))
            .andExpect(jsonPath("$.data.items[0].term").value("晚霞"))
            .andExpect(jsonPath("$.data.items[0].heatCount").value(2))
            .andExpect(jsonPath("$.data.items[1].term").value("操场夜跑"))
            .andExpect(jsonPath("$.data.items[1].heatCount").value(1))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(hotBody)
            .doesNotContain("违禁词")
            .doesNotContain("13800138000")
            .doesNotContain("test@szu.edu.cn")
            .doesNotContain("哈哈哈");

        // 4. 管理员查询/屏蔽/恢复已屏蔽热搜词（匿名 401，普通用户调用 403），屏蔽后立即从热搜隐藏并可在已屏蔽列表查看原因
        collaborators.logout();
        mvc.perform(get("/api/v1/admin/search/hot/blocked")).andExpect(status().isUnauthorized());

        collaborators.as(1, Role.USER);
        mvc.perform(get("/api/v1/admin/search/hot/blocked")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/search/hot/block")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"term\":\"操场夜跑\",\"blocked\":true}"))
            .andExpect(status().isForbidden());

        collaborators.as(9, Role.ADMIN);
        mvc.perform(post("/api/v1/admin/search/hot/block")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"term\":\"操场夜跑\",\"blocked\":true,\"reason\":\"测试屏蔽\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.blocked").value(true))
            .andExpect(jsonPath("$.data.reason").value("测试屏蔽"));

        mvc.perform(get("/api/v1/admin/search/hot/blocked"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.items[0].term").value("操场夜跑"))
            .andExpect(jsonPath("$.data.items[0].normalizedTerm").value("操场夜跑"))
            .andExpect(jsonPath("$.data.items[0].reason").value("测试屏蔽"))
            .andExpect(jsonPath("$.data.items[0].blockedBy").value(9))
            .andExpect(jsonPath("$.data.items[0].createdAt").isNotEmpty());

        mvc.perform(get("/api/v1/search/hot"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(1));

        // 管理员通过一键恢复解除屏蔽后，列表清空且热搜重新恢复展示
        mvc.perform(post("/api/v1/admin/search/hot/block")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"term\":\"操场夜跑\",\"blocked\":false}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.blocked").value(false));

        mvc.perform(get("/api/v1/admin/search/hot/blocked"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(0));

        mvc.perform(get("/api/v1/search/hot"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(2));

        // 5. 推进时钟超过 7 天窗口（+8天），"晚霞"过期不再出现在近7天热搜
        clock.advance(Duration.ofDays(8));
        mvc.perform(get("/api/v1/search/hot"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(0));
    }

    @Test
    void passesSelectedWritingStyleAndFiltersExistingTags() throws Exception {
        llmGatewayClient.setTransportForTest((sys, user, timeout) -> {
            assertThat(sys).contains("清新文艺", "不编造事实");
            assertThat(user).contains("晚霞", "生活");
            return "{\"suggestedText\":\"晚霞落在校园的肩头\",\"suggestedTags\":[\"生活\",\"校园晚霞\",\"校园晚霞\"],\"reason\":\"供参考\"}";
        });
        mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"操场看晚霞\",\"existingTags\":[\"生活\"],\"maxTags\":3,\"style\":\"LITERARY\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.autoApplied").value(false))
            .andExpect(jsonPath("$.data.suggestedText").value("晚霞落在校园的肩头"))
            .andExpect(jsonPath("$.data.suggestedTags.length()").value(1))
            .andExpect(jsonPath("$.data.suggestedTags[0]").value("校园晚霞"));
    }

    @Test
    void tagOnlyModelResultDoesNotEchoDraftAsGeneratedCaption() throws Exception {
        llmGatewayClient.setTransportForTest((sys, user, timeout) ->
            "{\"suggestedText\":null,\"suggestedTags\":[\"校园日常\"],\"reason\":\"标签建议\"}");

        mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"今天在校园散步\",\"maxTags\":2}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.engineMode").value("LLM"))
            .andExpect(jsonPath("$.data.suggestedText").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.data.suggestedTags[0]").value("校园日常"));
    }

    @Test
    void usesOnlySelectedExamplesAndKeepsDraftOutOfSystemMessage() throws Exception {
        long mediaId = uploadImageForSuggestion("style.png");
        var styles = PostWritingStyle.values();
        String draft = "周四19点还缺两名队友";
        for (var style : styles) {
            AtomicInteger calls = new AtomicInteger();
            llmGatewayClient.setTransportForTest(new LlmGatewayClient.LlmTransport() {
                private String answer(String sys, String user, boolean media) {
                    calls.incrementAndGet();
                    assertThat(sys).contains(style.label, "最多 2 个", "不编造事实", "没有依据的心理、动作").doesNotContain(draft);
                    assertThat(user).contains(draft);
                    for (var other : styles) {
                        if (style != other) assertThat(sys).doesNotContain(other.label);
                    }
                    assertThat(sys.lines().filter(line -> line.contains("→") && !line.contains("素材→表达"))
                        .distinct().count()).isEqualTo(20L);
                    assertThat(sys.contains("只补充画面")).isEqualTo(media);
                    return "{\"suggestedText\":\"周四19点还差两位，有人来吗？\",\"suggestedTags\":[]}";
                }
                @Override
                public String chatCompletion(String sys, String user, java.time.Duration timeout) {
                    return answer(sys, user, false);
                }
                @Override
                public String chatCompletionWithImages(String sys, String user, List<String> images, java.time.Duration timeout) {
                    return answer(sys, user, true);
                }
            });
            for (String ids : List.of("[]", "[" + mediaId + "]")) {
                mvc.perform(post("/api/v1/search/post-suggestions").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"text":"%s","style":"%s","maxTags":2,"mediaIds":%s}
                            """.formatted(draft, style, ids)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.engineMode").value("LLM"));
            }
            assertThat(calls).hasValue(2);
        }
    }

    @Test
    void rejectsUnknownWritingStyleBeforeCallingModel() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        llmGatewayClient.setTransportForTest((sys, user, timeout) -> {
            calls.incrementAndGet();
            return "{}";
        });
        mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"晚霞\",\"style\":\"UNKNOWN\"}"))
            .andExpect(status().isBadRequest());
        assertThat(calls).hasValue(0);
    }

    @Test
    void returnsReadOnlyDishAndTeacherSuggestionsWithoutAutoWriting() throws Exception {
        long postsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM posts", Long.class);
        long mediaBefore = mediaRepository.count();

        llmGatewayClient.setTransportForTest((sys, user, timeout) -> """
            {
              "suggestions": [
                {"targetType":"DISH","entityId":201,"reason":"正文提到在南区吃黄焖鸡米饭","confidence":0.95},
                {"targetType":"TEACHER","entityId":305,"reason":"正文提到软件工程课程的张老师","confidence":0.89},
                {"targetType":"DISH","entityId":99999,"reason":"不存在的实体应被服务端过滤","confidence":0.99}
              ]
            }
            """);

        mvc.perform(post("/api/v1/search/entity-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"午饭吃了黄焖鸡米饭，下午听了张老师的软件工程课\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.autoSaved").value(false))
            .andExpect(jsonPath("$.data.suggestions.length()").value(2))
            .andExpect(jsonPath("$.data.suggestions[0].targetType").value("DISH"))
            .andExpect(jsonPath("$.data.suggestions[0].entityId").value(201))
            .andExpect(jsonPath("$.data.suggestions[0].name").value("黄焖鸡米饭"))
            .andExpect(jsonPath("$.data.suggestions[1].targetType").value("TEACHER"))
            .andExpect(jsonPath("$.data.suggestions[1].entityId").value(305));

        // 严格确认系统建议不自动写库
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM posts", Long.class)).isEqualTo(postsBefore);
        assertThat(mediaRepository.count()).isEqualTo(mediaBefore);
        assertThat(mediaRepository.count()).isZero();

        // 验证文案润色与标签建议接口（只读不自动采用 + 规则回退）
        searchProperties.setLlmEnabled(false);
        mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"傍晚在操场看到了特别漂亮的晚霞\",\"existingTags\":[],\"maxTags\":3}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.autoApplied").value(false))
            .andExpect(jsonPath("$.data.engineMode").value("FALLBACK_KEYWORD"))
            .andExpect(jsonPath("$.data.suggestedTags").isArray())
            .andExpect(jsonPath("$.data.suggestedTags[0]").value("校园晚霞"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM posts", Long.class)).isEqualTo(postsBefore);
    }

    // ===== 第5周：发布建议 mediaIds 图片/视频联合建议 =====

    private long uploadImageForSuggestion(String name) throws Exception {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(64, 64, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = img.createGraphics();
        g.setColor(java.awt.Color.ORANGE);
        g.fillRect(0, 0, 64, 64);
        g.dispose();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", out);
        String body = mvc.perform(multipart("/api/v1/media")
                .file(new MockMultipartFile("file", name, "image/png", out.toByteArray())))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return json.readTree(body).path("data").path("mediaId").asLong();
    }

    @Test
    void postSuggestionsAcceptMediaOnlyWithoutText() throws Exception {
        long mediaId = uploadImageForSuggestion("only-media.png");
        // 用显式匿名类实现多模态 transport：捕获图片 data URL，确认是实际图像内容而非文件名/ID/URL
        AtomicInteger multimodalCalls = new AtomicInteger();
        llmGatewayClient.setTransportForTest(new LlmGatewayClient.LlmTransport() {
            @Override
            public String chatCompletion(String sys, String user, java.time.Duration timeout) {
                throw new AssertionError("有素材时应走多模态调用");
            }
            @Override
            public String chatCompletionWithImages(String sys, String user, List<String> images, java.time.Duration timeout) {
                multimodalCalls.incrementAndGet();
                assertThat(images).hasSize(1);
                assertThat(images.getFirst()).startsWith("data:image/jpeg;base64,");
                assertThat(user).doesNotContain("only-media.png", String.valueOf(mediaId), "http://");
                return "{\"suggestedText\":\"分享一张校园照片\",\"suggestedTags\":[\"校园摄影\"],\"reason\":\"依据画面\"}";
            }
        });

        // text 为空、只有 mediaIds：应成功，不报“请先填写想法”
        mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"\",\"existingTags\":[],\"maxTags\":3,\"mediaIds\":[" + mediaId + "]}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.suggestedText").value("分享一张校园照片"))
            .andExpect(jsonPath("$.data.suggestedTags[0]").value("校园摄影"));
        assertThat(multimodalCalls).hasValue(1);
    }

    @Test
    void postSuggestionsRejectOthersUnpublishedMediaAndBothEmpty() throws Exception {
        // text 与 mediaIds 都空 -> 400
        mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"\",\"mediaIds\":[]}"))
            .andExpect(status().isBadRequest());

        // 用户1上传素材，用户2（他人）尝试用于自己的建议 -> 400，且不调用模型
        collaborators.as(1, Role.USER);
        long mediaId = uploadImageForSuggestion("mine.png");
        AtomicInteger calls = new AtomicInteger();
        llmGatewayClient.setTransportForTest(new LlmGatewayClient.LlmTransport() {
            @Override
            public String chatCompletion(String s, String u, java.time.Duration t) { calls.incrementAndGet(); return "{}"; }
            @Override
            public String chatCompletionWithImages(String s, String u, List<String> i, java.time.Duration t) {
                calls.incrementAndGet(); return "{}";
            }
        });
        collaborators.as(2, Role.USER);
        mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"借用素材\",\"mediaIds\":[" + mediaId + "]}"))
            .andExpect(status().isBadRequest());
        assertThat(calls).hasValue(0);
        collaborators.as(1, Role.USER);
    }

    @Test
    void postSuggestionsHandleUnsupportedImageGatewayAndOverBudget() throws Exception {
        long mediaId = uploadImageForSuggestion("gate.png");
        // 网关明确不支持图像消息：记录真实返回并回退纯文字，不假装看图
        llmGatewayClient.setTransportForTest(new LlmGatewayClient.LlmTransport() {
            @Override
            public String chatCompletion(String sys, String user, java.time.Duration timeout) {
                assertThat(sys).contains("校园动态发布辅助助手");
                return "{\"suggestedText\":\"仅依据文字的建议\",\"suggestedTags\":[\"校园日常\"],\"reason\":\"文字建议\"}";
            }
            @Override
            public String chatCompletionWithImages(String sys, String user, List<String> images, java.time.Duration timeout) {
                throw new UnsupportedOperationException("网关不支持图像消息");
            }
        });
        mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"今天天气不错\",\"mediaIds\":[" + mediaId + "]}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.suggestedText").value("仅依据文字的建议"));

        // 重复素材 ID 触发“ID 无效”，验证边界在调用模型前拦截
        mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"测试\",\"mediaIds\":[" + mediaId + "," + mediaId + "]}"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void suggestionEnforces150CharsAnd2To10CharTags() throws Exception {
        String overlong = "晚".repeat(200);
        llmGatewayClient.setTransportForTest((sys, user, timeout) ->
            "{\"suggestedText\":\"" + overlong + "\",\"suggestedTags\":"
                + "[\"图\",\"#校园晚霞\",\"超过十个字的标签名称太长了\",\"正常标签\",\"A\"],\"reason\":\"ok\"}");
        String responseBody = mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"操场看晚霞\",\"existingTags\":[],\"maxTags\":5}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode data = json.readTree(responseBody).path("data");
        String suggested = data.path("suggestedText").asText();
        assertThat(suggested.codePointCount(0, suggested.length())).isEqualTo(150);
        assertThat(data.path("suggestedTags").size()).isEqualTo(2);
        assertThat(data.path("suggestedTags").get(0).asText()).isEqualTo("校园晚霞");
        assertThat(data.path("suggestedTags").get(1).asText()).isEqualTo("正常标签");
    }

    @Test
    void suggestionRejectsExpiredPendingMediaBeforeCallingModel() throws Exception {
        long mediaId = uploadImageForSuggestion("expired.png");
        clock.advance(Duration.ofHours(25));
        AtomicInteger calls = new AtomicInteger();
        llmGatewayClient.setTransportForTest((sys, user, timeout) -> {
            calls.incrementAndGet();
            return "{}";
        });
        mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"过期素材\",\"mediaIds\":[" + mediaId + "]}"))
            .andExpect(status().isBadRequest());
        assertThat(calls).hasValue(0);
    }

    @Test
    void suggestionRejectsWhenAllMediaFailToParseWithoutText() throws Exception {
        long mediaId = uploadImageForSuggestion("broken.png");
        // 删除物理文件制造读图失败：素材校验仍通过，但解析阶段全部失败
        try (Stream<Path> walk = Files.walk(tempStorageDir)) {
            walk.filter(Files::isRegularFile).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        }
        AtomicInteger calls = new AtomicInteger();
        llmGatewayClient.setTransportForTest(new LlmGatewayClient.LlmTransport() {
            @Override
            public String chatCompletion(String s, String u, Duration t) {
                calls.incrementAndGet();
                return "{\"suggestedText\":\"通用文案\",\"suggestedTags\":[],\"reason\":\"通用生成\"}";
            }
            @Override
            public String chatCompletionWithImages(String s, String u, List<String> i, Duration t) {
                calls.incrementAndGet();
                return "{}";
            }
        });

        // 只有素材、全部解析失败：明确提示重新选择素材或填写想法，绝不以通用文案冒充素材分析成功
        mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"\",\"mediaIds\":[" + mediaId + "]}"))
            .andExpect(status().isBadRequest())
            .andExpect(content().string(org.hamcrest.Matchers.containsString("请重新选择素材或填写想法")));
        assertThat(calls).hasValue(0);

        // 有正文时可用纯文字建议，但 reason 必须明确说明素材未解析、未据此生成画面描述
        mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"今天天气不错\",\"mediaIds\":[" + mediaId + "]}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.reason", org.hamcrest.Matchers.containsString("无法解析")))
            .andExpect(jsonPath("$.data.reason", org.hamcrest.Matchers.containsString("未据此生成画面描述")));
    }

    @Test
    void mediaOnlySuggestionReturnsActionableFailureOnModelTimeout() throws Exception {
        long mediaId = uploadImageForSuggestion("timeout-only-media.png");
        AtomicInteger multimodalCalls = new AtomicInteger();
        AtomicInteger textCalls = new AtomicInteger();
        llmGatewayClient.setTransportForTest(new LlmGatewayClient.LlmTransport() {
            @Override
            public String chatCompletion(String s, String u, Duration t) {
                textCalls.incrementAndGet();
                return "{\"suggestedText\":\"通用文案\",\"suggestedTags\":[\"校园日常\"],\"reason\":\"通用生成\"}";
            }
            @Override
            public String chatCompletionWithImages(String s, String u, List<String> i, Duration t) throws Exception {
                multimodalCalls.incrementAndGet();
                throw new TimeoutException("simulated gateway long tail");
            }
        });

        // 只有素材、没有文字想法、模型超时：明确失败状态 + 可操作提示，不返回空文案/凭空标签。
        String body = mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"\",\"mediaIds\":[" + mediaId + "]}"))
            .andExpect(status().isBadRequest())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("补充文字想法或稍后重试")
            .doesNotContain("suggestedText", "TimeoutException", "网关", "回退", "模型");
        assertThat(multimodalCalls).hasValue(1);
        assertThat(textCalls).hasValue(0); // 无正文不发起纯文字回退，额度只扣一次
    }

    @Test
    void mediaOnlySuggestionRejectsEmptyModelPayload() throws Exception {
        long mediaId = uploadImageForSuggestion("empty-payload.png");
        llmGatewayClient.setTransportForTest(new LlmGatewayClient.LlmTransport() {
            @Override
            public String chatCompletion(String s, String u, Duration t) {
                throw new AssertionError("有素材时应走多模态调用");
            }
            @Override
            public String chatCompletionWithImages(String s, String u, List<String> i, Duration t) {
                // 模型返回 200 但既无文案也无合规标签：不得标成 LLM 成功、不得回传空结果。
                return "{\"suggestedText\":\"\",\"suggestedTags\":[],\"reason\":\"\"}";
            }
        });
        String body = mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"\",\"mediaIds\":[" + mediaId + "]}"))
            .andExpect(status().isBadRequest())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("补充文字想法或稍后重试").doesNotContain("suggestedText", "\"LLM\"");
    }

    @Test
    void textSuggestionStillFallsBackWithActionableReasonOnTimeout() throws Exception {
        llmGatewayClient.setTransportForTest((s, u, t) -> {
            throw new TimeoutException("simulated timeout");
        });
        String body = mvc.perform(post("/api/v1/search/post-suggestions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"今天在图书馆看到晚霞\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.engineMode").value("FALLBACK_KEYWORD"))
            .andExpect(jsonPath("$.data.suggestedText").value("今天在图书馆看到晚霞"))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String reason = json.readTree(body).path("data").path("reason").asText();
        assertThat(reason).contains("可继续手动编辑或稍后重试")
            .doesNotContain("超时", "回退", "模型", "网关");
    }

    @Test
    void realGatewayHttp400FallsBackToTextWithBoundedCallsAndQuota() throws Exception {
        long mediaId = uploadImageForSuggestion("real-gateway.png");
        AtomicInteger requests = new AtomicInteger();
        List<String> bodies = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int n = requests.incrementAndGet();
            byte[] payload;
            if (n == 1) {
                // 真实网关以 HTTP 400 拒绝 image_url（与测试桩抛 UnsupportedOperationException 不同）
                payload = "{\"error\":{\"message\":\"image_url content is not supported\"}}"
                    .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(400, payload.length);
            } else {
                payload = ("{\"choices\":[{\"message\":{\"content\":"
                    + "\"{\\\"suggestedText\\\":\\\"仅依据文字的建议\\\",\\\"suggestedTags\\\":[\\\"校园日常\\\"],\\\"reason\\\":\\\"文字建议\\\"}\"}}]}")
                    .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, payload.length);
            }
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(payload);
            }
        });
        server.start();
        String originalBaseUrl = searchProperties.getLlmBaseUrl();
        searchProperties.setLlmBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        // 只给 1 次个人额度：纯文字回退若重复扣费会失败，借此验证额度只消耗一次
        searchProperties.setLlmDailyUserQuota(1);
        llmGatewayClient.resetTransportToDefault();
        llmGatewayClient.resetQuotaCountersForTest();
        try {
            mvc.perform(post("/api/v1/search/post-suggestions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"text\":\"今天天气不错\",\"mediaIds\":[" + mediaId + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suggestedText").value("仅依据文字的建议"));
            assertThat(requests).hasValue(2); // 最多 2 次模型调用
            assertThat(bodies).hasSize(2);
            assertThat(bodies.get(0)).contains("image_url");
            assertThat(bodies.get(1)).doesNotContain("image_url");
        } finally {
            server.stop(0);
            searchProperties.setLlmBaseUrl(originalBaseUrl);
            searchProperties.setLlmDailyUserQuota(10);
        }
    }

    @Test
    void imageFallbackUsesRemainingTotalTimeoutBudget() throws Exception {
        long mediaId = uploadImageForSuggestion("budget.png");
        suggestionMediaProperties.setTotalTimeoutMs(1200L);
        List<Duration> timeouts = new CopyOnWriteArrayList<>();
        llmGatewayClient.setTransportForTest(new LlmGatewayClient.LlmTransport() {
            @Override
            public String chatCompletion(String s, String u, Duration t) {
                timeouts.add(t);
                return "{\"suggestedText\":\"文字建议\",\"suggestedTags\":[],\"reason\":\"ok\"}";
            }
            @Override
            public String chatCompletionWithImages(String s, String u, List<String> i, Duration t) {
                timeouts.add(t);
                throw new UnsupportedOperationException("网关不支持图像消息");
            }
        });
        try {
            mvc.perform(post("/api/v1/search/post-suggestions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"text\":\"今天天气不错\",\"mediaIds\":[" + mediaId + "]}"))
                .andExpect(status().isOk());
            assertThat(timeouts).hasSize(SiteSearchService.MAX_SUGGESTION_LLM_CALLS);
            assertThat(timeouts.get(0).toMillis()).isLessThanOrEqualTo(1200L);
            assertThat(timeouts.get(1).toMillis()).isLessThanOrEqualTo(1200L); // 剩余总预算
        } finally {
            suggestionMediaProperties.setTotalTimeoutMs(15000L);
        }
    }
}
