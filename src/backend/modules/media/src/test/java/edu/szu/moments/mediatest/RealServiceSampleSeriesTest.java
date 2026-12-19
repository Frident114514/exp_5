package edu.szu.moments.mediatest;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.szu.moments.media.MediaProperties;
import edu.szu.moments.media.search.LlmGatewayClient;
import edu.szu.moments.media.search.SearchProperties;
import edu.szu.moments.media.search.SuggestionMediaProperties;
import edu.szu.moments.mediatest.TestMediaCollaboratorsConfig.TestCollaborators;
import edu.szu.moments.posts.PostModels.Role;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * M03 第5周复验 · 任务 1 连续样本采集（默认跳过）：
 * 走完整真实服务调用路径 MockMvc -> Controller -> SiteSearchService -> SuggestionMediaResolver
 * -> LlmGatewayClient 默认传输层 -> 真实网关，串行采集「仅文字 / 想法+图片 / 想法+视频关键帧」样本。
 *
 * 固定 glm-5.3-flash、llm-timeout-ms=15000、total-timeout-ms=15000、并发上限 2；
 * 密钥、网关地址、FFmpeg 路径只从环境变量注入。不隐藏重试、不擅自延长预算、不换模型。
 * 统计打印到 stdout（[M03-SAMPLE] 前缀）并写入 target/m03-sample-series.json，供文档誊录复核。
 */
@EnabledIfEnvironmentVariable(named = "MOMENTS_TEST_SAMPLE_SERIES", matches = "true")
@SpringBootTest(classes = TestMediaApplication.class,
    properties = "spring.main.allow-bean-definition-overriding=true")
@Import(SearchAndHotIntegrationTest.SearchTestStubsConfig.class)
@AutoConfigureMockMvc
class RealServiceSampleSeriesTest {

    private static final int SAMPLES_PER_CATEGORY = 10;
    private static Path tempStorageDir;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired LlmGatewayClient llmGatewayClient;
    @Autowired SearchProperties searchProperties;
    @Autowired SuggestionMediaProperties suggestionMediaProperties;
    @Autowired MediaProperties mediaProperties;
    @Autowired TestCollaborators collaborators;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) throws IOException {
        tempStorageDir = Files.createTempDirectory("m03-sample-store-");
        tempStorageDir.toFile().deleteOnExit();
        Path migrationDir = Files.createTempDirectory("m03-sample-migrations-");
        copyMigration("/fixtures/users-and-dependencies.sql", migrationDir.resolve("V1__test_dependencies.sql"));
        copyMigration("/db/migration-candidates/m02/posts.sql", migrationDir.resolve("V2__posts.sql"));
        copyMigration("/db/migration-candidates/m03/media.sql", migrationDir.resolve("V3__media_under_test.sql"));
        copyMigration("/db/migration-candidates/m03/search_hot.sql", migrationDir.resolve("V4__search_hot.sql"));
        TestMigrations.copyPostcardFormal(migrationDir.resolve("V5__postcard.sql"), true);

        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:m03_sample_series;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        registry.add("spring.datasource.username", () -> "sa");
        registry.add("spring.datasource.password", () -> "");
        registry.add("spring.flyway.locations", () -> "filesystem:" + migrationDir);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.open-in-view", () -> "false");
        registry.add("spring.jpa.properties.hibernate.jdbc.time_zone", () -> "UTC");
        registry.add("spring.jpa.properties.hibernate.type.preferred_instant_jdbc_type", () -> "TIMESTAMP");
        registry.add("moments.media.storage-dir", () -> tempStorageDir.toString());
        registry.add("moments.media.cleanup-enabled", () -> "false");
        registry.add("moments.media.ffmpeg-path", () -> envOrDefault("MOMENTS_TEST_FFMPEG", "nonexistent-ffmpeg"));
        registry.add("moments.search.llm-enabled", () -> "true");
        registry.add("moments.search.llm-base-url", () -> envOrDefault("MOMENTS_LLM_BASE_URL", "https://api.66api.ai/v1"));
        registry.add("moments.search.llm-api-key", () -> Objects.requireNonNullElse(System.getenv("MOMENTS_LLM_API_KEY"), "test-key-never-exposed"));
        registry.add("moments.search.llm-model", () -> envOrDefault("MOMENTS_LLM_MODEL", "glm-5.3-flash"));
        registry.add("moments.search.llm-timeout-ms", () -> "15000");
        registry.add("moments.search.llm-daily-global-quota", () -> "500");
        registry.add("moments.search.llm-daily-user-quota", () -> "500");
        registry.add("moments.search.hot-window-days", () -> "7");
        registry.add("moments.search.hot-top-limit", () -> "10");
        registry.add("spring.main.allow-bean-definition-overriding", () -> "true");
        registry.add("spring.main.banner-mode", () -> "off");
    }

    private static void copyMigration(String resource, Path target) throws IOException {
        try (InputStream in = RealServiceSampleSeriesTest.class.getResourceAsStream(resource)) {
            String sql = new String(Objects.requireNonNull(in, "Missing resource: " + resource).readAllBytes(),
                StandardCharsets.UTF_8)
                .replace("COLLATE=utf8mb4_0900_bin", "").replace("COLLATE utf8mb4_0900_bin", "");
            Files.writeString(target, sql, StandardCharsets.UTF_8);
        }
        target.toFile().deleteOnExit();
        target.getParent().toFile().deleteOnExit();
    }

    @BeforeEach
    void setUp() {
        String key = System.getenv("MOMENTS_LLM_API_KEY");
        Assumptions.assumeTrue(key != null && !key.isBlank(), "未提供真实网关密钥");
        collaborators.as(1, Role.USER);
        jdbc.update("DELETE FROM users");
        jdbc.update("INSERT INTO users(id, nickname, role, status) VALUES (1, '采样测试账号', 'USER', 'ACTIVE')");
        llmGatewayClient.resetTransportToDefault(); // 真实 HTTP 传输层，不用桩
        llmGatewayClient.resetQuotaCountersForTest();
        searchProperties.setLlmEnabled(true);
        searchProperties.setLlmBaseUrl(envOrDefault("MOMENTS_LLM_BASE_URL", "https://api.66api.ai/v1"));
        searchProperties.setLlmApiKey(key);
        searchProperties.setLlmModel(envOrDefault("MOMENTS_LLM_MODEL", "glm-5.3-flash"));
        searchProperties.setLlmTimeoutMs(15000);
        searchProperties.setLlmDailyGlobalQuota(500);
        searchProperties.setLlmDailyUserQuota(500);
        suggestionMediaProperties.setTotalTimeoutMs(15000L);
        suggestionMediaProperties.setVideoFramesEnabled(true);
        suggestionMediaProperties.setVideoFrameCount(2);
        mediaProperties.setFfmpegPath(envOrDefault("MOMENTS_TEST_FFMPEG", "nonexistent-ffmpeg"));
    }

    @Test
    void collectSerialSamplesAcrossTextImageAndVideoKeyframes() throws Exception {
        log("运行环境: model=%s baseUrl=%s llmTimeoutMs=%s totalTimeoutMs=%s videoFrames=%s ffmpegPath=%s",
            searchProperties.getLlmModel(), searchProperties.getLlmBaseUrl(),
            searchProperties.getLlmTimeoutMs(), suggestionMediaProperties.getTotalTimeoutMs(),
            suggestionMediaProperties.getVideoFrameCount(), mediaProperties.getFfmpegPath());
        log("Java 出口: https.proxyHost=%s https.proxyPort=%s http.proxyHost=%s HTTPS_PROXY(env)=%s",
            System.getProperty("https.proxyHost"), System.getProperty("https.proxyPort"),
            System.getProperty("http.proxyHost"), System.getenv("HTTPS_PROXY"));
        log("FFmpeg 版本: %s", ffmpegVersion());

        long smallImage = uploadSmallImage();
        long photo = uploadPhoto();
        long video = uploadVideo();
        log("实际使用素材: 小图=%d(%s) 照片=%d(%s) 视频=%d(%s)",
            smallImage, describe(smallImage), photo, describe(photo), video, describe(video));

        Map<String, Category> results = new LinkedHashMap<>();
        results.put("仅文字", sample("仅文字", "{\"text\":\"今天在图书馆看到晚霞\",\"maxTags\":3}", SAMPLES_PER_CATEGORY));
        // 图片样本交替覆盖小图与常见手机照片
        List<String> imageRequests = new ArrayList<>();
        for (int i = 0; i < SAMPLES_PER_CATEGORY; i++) {
            imageRequests.add("{\"text\":\"分享一张校园照片\",\"maxTags\":3,\"mediaIds\":["
                + (i % 2 == 0 ? smallImage : photo) + "]}");
        }
        results.put("想法+图片", sample("想法+图片", imageRequests));
        List<String> videoRequests = new ArrayList<>();
        for (int i = 0; i < SAMPLES_PER_CATEGORY; i++) {
            videoRequests.add("{\"text\":\"记录一段校园日常\",\"maxTags\":3,\"mediaIds\":[" + video + "]}");
        }
        results.put("想法+视频关键帧", sample("想法+视频关键帧", videoRequests));

        StringBuilder report = new StringBuilder();
        for (var entry : results.entrySet()) {
            Category c = entry.getValue();
            log("类别=%s 总数=%d 模型成功=%d 超时=%d 其他失败=%d 规则回退=%d 明确失败(400)=%d 不支持图像回退=%d P50=%dms P95=%dms",
                entry.getKey(), c.total, c.modelSuccess, c.timeout, c.otherFailure, c.ruleFallback,
                c.actionableFailure, c.imageFallback, percentile(c.times, 0.5), percentile(c.times, 0.95));
            for (String line : c.details) {
                log("  %s %s", entry.getKey(), line);
            }
            report.append("{\"category\":\"").append(entry.getKey()).append("\",\"total\":").append(c.total)
                .append(",\"modelSuccess\":").append(c.modelSuccess).append(",\"timeout\":").append(c.timeout)
                .append(",\"otherFailure\":").append(c.otherFailure).append(",\"ruleFallback\":").append(c.ruleFallback)
                .append(",\"actionableFailure\":").append(c.actionableFailure)
                .append(",\"imageFallback\":").append(c.imageFallback)
                .append(",\"p50Ms\":").append(percentile(c.times, 0.5))
                .append(",\"p95Ms\":").append(percentile(c.times, 0.95)).append("},\n");
        }
        Path out = Path.of("target", "m03-sample-series.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, "[" + report.toString().replaceAll(",\\s*$", "") + "]\n", StandardCharsets.UTF_8);
        log("结果已写入 %s", out.toAbsolutePath());

        for (Category c : results.values()) {
            assertThat(c.total).isEqualTo(SAMPLES_PER_CATEGORY);
            assertThat(c.modelSuccess + c.timeout + c.otherFailure + c.ruleFallback + c.actionableFailure)
                .as("每次样本都必须有明确归类，不得丢弃超时或失败").isEqualTo(SAMPLES_PER_CATEGORY);
        }
    }

    private Category sample(String name, String payload, int count) throws Exception {
        List<String> requests = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            requests.add(payload);
        }
        return sample(name, requests);
    }

    private Category sample(String name, List<String> payloads) throws Exception {
        Category c = new Category();
        for (int i = 0; i < payloads.size(); i++) {
            long start = System.nanoTime();
            MvcResult result = mvc.perform(post("/api/v1/search/post-suggestions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(payloads.get(i)))
                .andReturn();
            long ms = (System.nanoTime() - start) / 1_000_000L;
            String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
            int status = result.getResponse().getStatus();
            JsonNode data = json.readTree(body).path("data");
            String mode = data.path("engineMode").asText("");
            String fb = data.path("fallbackReason").asText("");
            String suggested = data.path("suggestedText").asText("");
            String outcome;
            c.total++;
            c.times.add(ms);
            if (status == 400) {
                c.actionableFailure++;
                outcome = "明确失败(400):" + json.readTree(body).path("message").asText("").replaceAll("\\s+", " ");
            } else if ("LLM".equals(mode) && !suggested.isBlank()) {
                c.modelSuccess++;
                outcome = "模型生成成功";
            } else if (fb.contains("超时")) {
                c.timeout++;
                outcome = "超时:" + fb;
            } else if ("FALLBACK_KEYWORD".equals(mode)) {
                c.ruleFallback++;
                outcome = "规则回退:" + fb;
            } else {
                c.otherFailure++;
                outcome = "其他失败(status=" + status + ",mode=" + mode + ",fb=" + fb + ")";
            }
            if (fb.contains("不支持图像")) {
                c.imageFallback++;
            }
            c.details.add(String.format("#%02d %dms %s", i + 1, ms, outcome));
        }
        return c;
    }

    private long uploadSmallImage() throws Exception {
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.ORANGE);
        g.fillRect(0, 0, 64, 64);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(img, "png", out)).isTrue();
        return upload(new MockMultipartFile("file", "small-image.png", "image/png", out.toByteArray()));
    }

    private long uploadPhoto() throws Exception {
        ClassPathResource res = new ClassPathResource("postcard-backgrounds/szu-library.jpg");
        Assumptions.assumeTrue(res.exists(), "缺少测试用常见照片素材");
        byte[] bytes = res.getInputStream().readAllBytes();
        return upload(new MockMultipartFile("file", "campus-photo.jpg", "image/jpeg", bytes));
    }

    private long uploadVideo() throws Exception {
        String ffmpeg = System.getenv("MOMENTS_TEST_FFMPEG");
        Assumptions.assumeTrue(ffmpeg != null && !ffmpeg.isBlank(), "未提供真实 FFmpeg 路径");
        Path video = Files.createTempFile("m03-sample-", ".mp4");
        Process p = new ProcessBuilder(ffmpeg, "-y", "-f", "lavfi", "-i",
            "testsrc=size=320x240:rate=10:duration=6", "-pix_fmt", "yuv420p",
            "-c:v", "libx264", "-preset", "ultrafast", video.toString())
            .redirectErrorStream(true).start();
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
        Assumptions.assumeTrue(p.exitValue() == 0 && Files.size(video) > 0, "本机 ffmpeg 无法生成测试视频");
        return upload(new MockMultipartFile("file", "campus-clip.mp4", "video/mp4", Files.readAllBytes(video)));
    }

    private long upload(MockMultipartFile file) throws Exception {
        MvcResult result = mvc.perform(multipart("/api/v1/media").file(file)).andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        long id = json.readTree(body).path("data").path("mediaId").asLong();
        assertThat(id).as("上传响应 status=%s body=%s", result.getResponse().getStatus(),
            body.substring(0, Math.min(400, body.length()))).isPositive();
        return id;
    }

    private String describe(long id) {
        return "mediaId=" + id;
    }

    private String ffmpegVersion() {
        String ffmpeg = System.getenv("MOMENTS_TEST_FFMPEG");
        if (ffmpeg == null || ffmpeg.isBlank()) {
            return "未配置";
        }
        try {
            Process p = new ProcessBuilder(ffmpeg, "-version").redirectErrorStream(true).start();
            String first = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).lines().findFirst().orElse("");
            p.waitFor(10, TimeUnit.SECONDS);
            return first;
        } catch (Exception e) {
            return "读取失败:" + e.getClass().getSimpleName();
        }
    }

    private static long percentile(List<Long> times, double q) {
        if (times.isEmpty()) {
            return 0;
        }
        List<Long> sorted = new ArrayList<>(times);
        sorted.sort(Comparator.naturalOrder());
        int idx = (int) Math.ceil(q * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, idx)));
    }

    private static void log(String format, Object... args) {
        System.out.println("[M03-SAMPLE] " + String.format(format, args));
    }

    private static String envOrDefault(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static final class Category {
        int total;
        int modelSuccess;
        int timeout;
        int otherFailure;
        int ruleFallback;
        int actionableFailure;
        int imageFallback;
        final List<Long> times = new ArrayList<>();
        final List<String> details = new ArrayList<>();
    }
}
