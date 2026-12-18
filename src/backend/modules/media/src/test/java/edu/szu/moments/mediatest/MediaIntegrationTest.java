package edu.szu.moments.mediatest;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.szu.moments.media.*;
import edu.szu.moments.mediatest.TestMediaCollaboratorsConfig.MutableClock;
import edu.szu.moments.mediatest.TestMediaCollaboratorsConfig.TestCollaborators;
import edu.szu.moments.posts.PostModels.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static edu.szu.moments.mediatest.MediaInputAndRangeTest.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(
    classes = TestMediaApplication.class,
    properties = "spring.main.allow-bean-definition-overriding=true"
)
@AutoConfigureMockMvc
class MediaIntegrationTest {
    private static Path tempStorageDir;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired TestCollaborators collaborators;
    @Autowired MutableClock clock;
    @Autowired MediaService mediaService;
    @Autowired MediaStorage mediaStorage;
    @Autowired MediaRepository mediaRepository;
    @Autowired PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) throws IOException {
        tempStorageDir = Files.createTempDirectory("m03-media-store-");
        tempStorageDir.toFile().deleteOnExit();

        String envUrl = System.getenv("M03_TEST_DB_URL");
        String url = (envUrl != null && !envUrl.isBlank())
            ? envUrl
            : "jdbc:h2:mem:m03_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        boolean isH2 = url.startsWith("jdbc:h2:");

        Path migrationDir = Files.createTempDirectory("m03-migrations-");
        copyMigration("/fixtures/users-and-dependencies.sql", migrationDir.resolve("V1__test_dependencies.sql"), isH2);
        copyMigration("/db/migration-candidates/m02/posts.sql", migrationDir.resolve("V2__posts.sql"), isH2);
        copyMigration("/db/migration-candidates/m03/media.sql", migrationDir.resolve("V3__media_under_test.sql"), isH2);
        copyMigration("/db/migration-candidates/m03/postcard.sql", migrationDir.resolve("V5__postcard.sql"), isH2);

        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> Objects.requireNonNullElse(System.getenv("M03_TEST_DB_USER"), "sa"));
        registry.add("spring.datasource.password", () -> Objects.requireNonNullElse(System.getenv("M03_TEST_DB_PASSWORD"), ""));
        registry.add("spring.flyway.locations", () -> "filesystem:" + migrationDir);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.open-in-view", () -> "false");
        registry.add("spring.jpa.properties.hibernate.jdbc.time_zone", () -> "UTC");
        registry.add("spring.jpa.properties.hibernate.type.preferred_instant_jdbc_type", () -> "TIMESTAMP");
        registry.add("moments.media.storage-dir", () -> tempStorageDir.toString());
        registry.add("moments.media.max-image-bytes", () -> "2048");
        registry.add("moments.media.max-video-bytes", () -> "4096");
        registry.add("moments.media.pending-expire-hours", () -> "24");
        registry.add("moments.media.cleanup-enabled", () -> "false");
        registry.add("moments.media.hls-segment-bytes", () -> "300");
        registry.add("moments.media.ffmpeg-path", () -> "nonexistent-ffmpeg-in-integration-test");
        registry.add("spring.main.allow-bean-definition-overriding", () -> "true");
        registry.add("spring.main.banner-mode", () -> "off");
    }

    private static void copyMigration(String resource, Path target, boolean stripMySqlCollationForH2) throws IOException {
        try (InputStream in = MediaIntegrationTest.class.getResourceAsStream(resource)) {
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
        for (String table : List.of("fixture_audit", "fixture_ratings", "media", "post_tags", "posts", "tags", "memory_postcards", "users")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update(
            "INSERT INTO users(id, nickname, role, status) VALUES " +
            "(1, '测试用户甲', 'USER', 'ACTIVE'), " +
            "(2, '测试用户乙', 'USER', 'ACTIVE'), " +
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
        clock.set(Instant.parse("2026-11-18T10:00:00Z"));
        collaborators.as(1, Role.USER);
    }

    @AfterEach
    void tearDown() {
        collaborators.logout();
    }

    private long uploadMedia(MockMultipartFile file) throws Exception {
        String body = mvc.perform(multipart("/api/v1/media").file(file))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("OK"))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode data = json.readTree(body).get("data");
        return data.get("mediaId").asLong();
    }

    private long createPost(String payloadJson) throws Exception {
        String body = mvc.perform(post("/api/v1/posts").contentType("application/json").content(payloadJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("OK"))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return json.readTree(body).path("data").path("id").asLong();
    }

    private long countFilesOnDisk() throws IOException {
        try (Stream<Path> walk = Files.walk(tempStorageDir)) {
            return walk.filter(Files::isRegularFile).count();
        }
    }

    @Test
    void C01_uploadsValidFormatsAndRejectsOversizedFilesWithoutResidue() throws Exception {
        long jpgId = uploadMedia(new MockMultipartFile("file", "../../unsafe/campus.JPG", "image/jpeg", jpegBytes(512)));
        long pngId = uploadMedia(new MockMultipartFile("file", "icon.png", "image/png", pngBytes(512)));
        long webpId = uploadMedia(new MockMultipartFile("file", "card.webp", "image/webp", webpBytes(512)));
        long mp4Id = uploadMedia(new MockMultipartFile("file", "vlog.mp4", "video/mp4", mp4Bytes(1024)));

        MediaEntity jpg = mediaRepository.findById(jpgId).orElseThrow();
        assertThat(jpg.getStorageKey())
            .matches("^2026/11/18/[0-9a-f-]{36}\\.jpg$")
            .doesNotContain("campus")
            .doesNotContain("..");
        assertThat(countFilesOnDisk()).isEqualTo(4);

        // 超限图片 (2049 > 2048) 与超限视频 (4097 > 4096) 返回 413 且不新增记录或磁盘文件
        mvc.perform(multipart("/api/v1/media").file(new MockMultipartFile("file", "over.jpg", "image/jpeg", jpegBytes(2049))))
            .andExpect(status().isPayloadTooLarge())
            .andExpect(jsonPath("$.code").value("FILE_TOO_LARGE"));

        mvc.perform(multipart("/api/v1/media").file(new MockMultipartFile("file", "over.mp4", "video/mp4", mp4Bytes(4097))))
            .andExpect(status().isPayloadTooLarge())
            .andExpect(jsonPath("$.code").value("FILE_TOO_LARGE"));

        assertThat(mediaRepository.count()).isEqualTo(4);
        assertThat(countFilesOnDisk()).isEqualTo(4);
        assertThat(List.of(jpgId, pngId, webpId, mp4Id)).hasSize(4);
    }

    @Test
    void C02_rejectsInvalidTypeSpoofedMimeAndUnauthorizedRolesWithoutResidue() throws Exception {
        for (MockMultipartFile bad : List.of(
                new MockMultipartFile("file", "empty.jpg", "image/jpeg", new byte[0]),
                new MockMultipartFile("file", "note.txt", "text/plain", "text".getBytes(StandardCharsets.UTF_8)),
                new MockMultipartFile("file", "fake.jpg", "image/jpeg", "fake-binary".getBytes(StandardCharsets.UTF_8)),
                new MockMultipartFile("file", "bad.gif", "image/jpeg", jpegBytes(128)))) {
            mvc.perform(multipart("/api/v1/media").file(bad))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(400, 415));
        }

        // 未登录 -> 401，管理员上传 -> 403
        collaborators.logout();
        mvc.perform(multipart("/api/v1/media").file(new MockMultipartFile("file", "a.jpg", "image/jpeg", jpegBytes(128))))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        collaborators.as(9, Role.ADMIN);
        mvc.perform(multipart("/api/v1/media").file(new MockMultipartFile("file", "a.jpg", "image/jpeg", jpegBytes(128))))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(mediaRepository.count()).isZero();
        assertThat(countFilesOnDisk()).isZero();
    }

    @Test
    void C03_blocksPendingAndDeletedPostMediaWhileAllowingPublishedMedia() throws Exception {
        byte[] imgBytes = jpegBytes(600);
        long mediaId = uploadMedia(new MockMultipartFile("file", "view.jpg", "image/jpeg", imgBytes));

        // PENDING 状态尚未绑定动态：公开读取拒绝 (404)
        collaborators.logout();
        mvc.perform(get("/api/v1/media/" + mediaId + "/content"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        // 用户甲发布动态绑定该媒体
        collaborators.as(1, Role.USER);
        long postId = createPost("{\"text\":\"图文动态\",\"mediaIds\":[" + mediaId + "],\"tags\":[\"校园\"]}");

        // 公开详情与公开媒体内容均可正常读取
        collaborators.logout();
        mvc.perform(get("/api/v1/posts/" + postId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.media[0].id").value(mediaId))
            .andExpect(jsonPath("$.data.media[0].url").value("/api/v1/media/" + mediaId + "/content"));

        mvc.perform(get("/api/v1/media/" + mediaId + "/content"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "image/jpeg"))
            .andExpect(header().string(HttpHeaders.ACCEPT_RANGES, "bytes"))
            .andExpect(content().bytes(imgBytes));

        // 作者删除动态后，媒体通过 PostAccess 校验立即不可公开读取 (404)
        collaborators.as(1, Role.USER);
        mvc.perform(delete("/api/v1/posts/" + postId)).andExpect(status().isOk());

        collaborators.logout();
        mvc.perform(get("/api/v1/media/" + mediaId + "/content"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void C03_hidesMediaWhenAdminDeletesPostOrAuthorIsDisabled() throws Exception {
        long media1 = uploadMedia(new MockMultipartFile("file", "p1.png", "image/png", pngBytes(400)));
        long media2 = uploadMedia(new MockMultipartFile("file", "p2.png", "image/png", pngBytes(400)));
        long post1 = createPost("{\"text\":\"动态1\",\"mediaIds\":[" + media1 + "]}");
        long post2 = createPost("{\"text\":\"动态2\",\"mediaIds\":[" + media2 + "]}");

        // 管理员删除 post1 -> media1 不可读
        collaborators.as(9, Role.ADMIN);
        mvc.perform(delete("/api/v1/admin/posts/" + post1)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/media/" + media1 + "/content")).andExpect(status().isNotFound());

        // 禁用作者用户 1 -> media2 同样被 PostAccess 拦截返回 404
        jdbc.update("UPDATE users SET status = 'DISABLED' WHERE id = 1");
        mvc.perform(get("/api/v1/media/" + media2 + "/content")).andExpect(status().isNotFound());
        assertThat(post2).isPositive();
    }

    @Test
    void C04_supportsFullAndByteRangeStreamingForPublishedMp4And416ForInvalidRange() throws Exception {
        byte[] videoBytes = mp4Bytes(1200);
        long videoId = uploadMedia(new MockMultipartFile("file", "demo.mp4", "video/mp4", videoBytes));
        createPost("{\"text\":\"校园视频\",\"mediaIds\":[" + videoId + "]}");

        collaborators.logout();

        // 1. 普通请求 -> 200 OK
        mvc.perform(get("/api/v1/media/" + videoId + "/content"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "video/mp4"))
            .andExpect(header().string(HttpHeaders.ACCEPT_RANGES, "bytes"))
            .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, 1200L))
            .andExpect(content().bytes(videoBytes));

        // 2. 合法前段 Range: bytes=0-199 -> 206 Partial Content
        mvc.perform(get("/api/v1/media/" + videoId + "/content")
                .header(HttpHeaders.RANGE, "bytes=0-199"))
            .andExpect(status().isPartialContent())
            .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes 0-199/1200"))
            .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, 200L))
            .andExpect(content().bytes(Arrays.copyOfRange(videoBytes, 0, 200)));

        // 3. 拖动进度条中段 Range: bytes=400-899 -> 206 Partial Content
        mvc.perform(get("/api/v1/media/" + videoId + "/content")
                .header(HttpHeaders.RANGE, "bytes=400-899"))
            .andExpect(status().isPartialContent())
            .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes 400-899/1200"))
            .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, 500L))
            .andExpect(content().bytes(Arrays.copyOfRange(videoBytes, 400, 900)));

        // 4. 不可满足 Range: bytes=2000-2500 -> 416 Range Not Satisfiable
        mvc.perform(get("/api/v1/media/" + videoId + "/content")
                .header(HttpHeaders.RANGE, "bytes=2000-2500"))
            .andExpect(status().isRequestedRangeNotSatisfiable())
            .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes */1200"))
            .andExpect(jsonPath("$.code").value("RANGE_NOT_SATISFIABLE"));
    }

    @Test
    void C05_enforcesMediaOwnershipPreventsReuseAndSupportsEditKeepAndReplace() throws Exception {
        long img1 = uploadMedia(new MockMultipartFile("file", "1.jpg", "image/jpeg", jpegBytes(300)));
        long img2 = uploadMedia(new MockMultipartFile("file", "2.jpg", "image/jpeg", jpegBytes(300)));
        long img3 = uploadMedia(new MockMultipartFile("file", "3.jpg", "image/jpeg", jpegBytes(300)));

        // 用户乙尝试绑定用户甲上传的 img1 -> 403 FORBIDDEN，且不产生半成品动态
        collaborators.as(2, Role.USER);
        mvc.perform(post("/api/v1/posts").contentType("application/json")
                .content("{\"text\":\"盗用媒体\",\"mediaIds\":[" + img1 + "]}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // 用户甲正常创建动态绑定 [img1, img2]
        collaborators.as(1, Role.USER);
        long postA = createPost("{\"text\":\"动态A\",\"mediaIds\":[" + img1 + "," + img2 + "]}");

        // 用户甲尝试将已绑定 postA 的 img1 再次绑定到新动态 postB -> 409 CONFLICT
        mvc.perform(post("/api/v1/posts").contentType("application/json")
                .content("{\"text\":\"重复绑定\",\"mediaIds\":[" + img1 + "]}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("CONFLICT"));

        // 用户甲编辑 postA，保留 img2 并替换为 [img2, img3]，移除 img1
        mvc.perform(patch("/api/v1/posts/" + postA).contentType("application/json")
                .content("{\"mediaIds\":[" + img2 + "," + img3 + "]}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.media.length()").value(2))
            .andExpect(jsonPath("$.data.media[0].id").value(img2))
            .andExpect(jsonPath("$.data.media[1].id").value(img3));

        // 被编辑移除的 img1 已解绑为 PENDING，不再允许公开读取 (404)；img2 与 img3 正常可读 (200)
        collaborators.logout();
        mvc.perform(get("/api/v1/media/" + img1 + "/content")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/media/" + img2 + "/content")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/media/" + img3 + "/content")).andExpect(status().isOk());
    }

    @Test
    void C06_cleansOnlyExpiredPendingAndEditRemovedMediaWhileKeepingActiveAndFreshMedia() throws Exception {
        // T0 (10:00): 上传 timeoutPending（一直不绑定）、removedByEdit（先绑定后在 10:30 解绑）、activeBound（保持绑定）
        long timeoutPending = uploadMedia(new MockMultipartFile("file", "old.jpg", "image/jpeg", jpegBytes(300)));
        long removedByEdit = uploadMedia(new MockMultipartFile("file", "edit.jpg", "image/jpeg", jpegBytes(300)));
        long activeBound = uploadMedia(new MockMultipartFile("file", "active.jpg", "image/jpeg", jpegBytes(300)));

        long postId = createPost("{\"text\":\"测试清理\",\"mediaIds\":[" + removedByEdit + "," + activeBound + "]}");

        // 推进 30 分钟 (10:30)：编辑动态移除 removedByEdit，保留 activeBound
        clock.advance(Duration.ofMinutes(30));
        mvc.perform(patch("/api/v1/posts/" + postId).contentType("application/json")
                .content("{\"mediaIds\":[" + activeBound + "]}"))
            .andExpect(status().isOk());

        // 推进 23 小时 (次日 09:30)：上传 freshPending
        clock.advance(Duration.ofHours(23));
        long freshPending = uploadMedia(new MockMultipartFile("file", "fresh.jpg", "image/jpeg", jpegBytes(300)));

        // 再推进 2 小时 (次日 11:30)：此时 timeoutPending (25.5h) 与 removedByEdit (解绑后 25h) 均已超过 24h，freshPending 仅 2h
        clock.advance(Duration.ofHours(2));
        var summary = mediaService.cleanupExpiredPending();

        assertThat(summary.cleanedCount()).isEqualTo(2);
        assertThat(summary.mediaIds()).containsExactlyInAnyOrder(timeoutPending, removedByEdit);

        // 验证已超时文件从磁盘移除且状态为 DELETED，活跃文件与未超时文件仍完好
        assertThat(mediaRepository.findById(timeoutPending).orElseThrow().getStatus().name()).isEqualTo("DELETED");
        assertThat(mediaRepository.findById(removedByEdit).orElseThrow().getStatus().name()).isEqualTo("DELETED");
        assertThat(mediaRepository.findById(freshPending).orElseThrow().getStatus().name()).isEqualTo("PENDING");
        assertThat(mediaRepository.findById(activeBound).orElseThrow().getStatus().name()).isEqualTo("ACTIVE");
        assertThat(countFilesOnDisk()).isEqualTo(2);

        collaborators.logout();
        mvc.perform(get("/api/v1/media/" + activeBound + "/content")).andExpect(status().isOk());
    }

    @Test
    void C06_cleansUpFilesOnStreamFailureAndDatabaseTransactionRollback() throws Exception {
        // 1. 文件流读取/写入中途抛 IOException：不产生数据库记录或残留文件
        MockMultipartFile brokenStreamFile = new MockMultipartFile("file", "broken.jpg", "image/jpeg", jpegBytes(256)) {
            private int calls = 0;
            @Override
            public InputStream getInputStream() throws IOException {
                calls++;
                if (calls == 1) {
                    return new ByteArrayInputStream(jpegBytes(256));
                }
                throw new IOException("模拟磁盘写入流中断");
            }
        };
        mvc.perform(multipart("/api/v1/media").file(brokenStreamFile))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
        assertThat(mediaRepository.count()).isZero();
        assertThat(countFilesOnDisk()).isZero();

        // 2. 数据库事务回滚时：通过 TransactionSynchronization 自动删除已落盘物理文件
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        MockMultipartFile validFile = new MockMultipartFile("file", "rollback.jpg", "image/jpeg", jpegBytes(256));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            mediaService.upload(validFile);
            throw new IllegalStateException("模拟外层事务失败回滚");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(mediaRepository.count()).isZero();
        assertThat(countFilesOnDisk()).isZero();
    }

    @Test
    void X03_supportsHeadEtag304ThumbnailMetaAndByteRangeHlsReassembly() throws Exception {
        byte[] imgBytes = jpegBytes(600);
        long imgId = uploadMedia(new MockMultipartFile("file", "pic.jpg", "image/jpeg", imgBytes));
        byte[] videoBytes = mp4Bytes(1200);
        long videoId = uploadMedia(new MockMultipartFile("file", "clip.mp4", "video/mp4", videoBytes));

        createPost("{\"text\":\"图片测试\",\"mediaIds\":[" + imgId + "]}");
        long videoPostId = createPost("{\"text\":\"视频HLS测试\",\"mediaIds\":[" + videoId + "]}");

        collaborators.logout();

        // 1. HEAD + ETag + 304 Not Modified
        var headRes = mvc.perform(head("/api/v1/media/" + imgId + "/content"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.ACCEPT_RANGES, "bytes"))
            .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, 600L))
            .andExpect(header().exists(HttpHeaders.ETAG))
            .andReturn();
        String etag = headRes.getResponse().getHeader(HttpHeaders.ETAG);

        mvc.perform(get("/api/v1/media/" + imgId + "/content")
                .header(HttpHeaders.IF_NONE_MATCH, etag))
            .andExpect(status().isNotModified());

        // 2. 缩略图与 Meta 信息接口
        mvc.perform(get("/api/v1/media/" + imgId + "/thumbnail"))
            .andExpect(status().isOk())
            .andExpect(content().bytes(imgBytes));

        mvc.perform(get("/api/v1/media/" + videoId + "/meta"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.id").value(videoId))
            .andExpect(jsonPath("$.data.size").value(1200))
            .andExpect(jsonPath("$.data.sha256").isNotEmpty())
            .andExpect(jsonPath("$.data.hlsUrl").value("/api/v1/media/" + videoId + "/hls/index.m3u8"))
            .andExpect(jsonPath("$.data.videoInfo.streamMode").value("JAVA_BYTERANGE_HLS"));

        // 3. 读取 HLS index.m3u8 并按每个 #EXT-X-BYTERANGE 切片拉取 HTTP 206 拼接还原原视频
        String m3u8 = mvc.perform(get("/api/v1/media/" + videoId + "/hls/index.m3u8"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/vnd.apple.mpegurl"))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        java.io.ByteArrayOutputStream reassembled = new java.io.ByteArrayOutputStream();
        for (String line : m3u8.split("\n")) {
            if (line.startsWith("#EXT-X-BYTERANGE:")) {
                String[] parts = line.substring("#EXT-X-BYTERANGE:".length()).trim().split("@");
                long len = Long.parseLong(parts[0]);
                long offset = Long.parseLong(parts[1]);
                long end = offset + len - 1;
                byte[] slice = mvc.perform(get("/api/v1/media/" + videoId + "/content")
                        .header(HttpHeaders.RANGE, "bytes=" + offset + "-" + end))
                    .andExpect(status().isPartialContent())
                    .andReturn().getResponse().getContentAsByteArray();
                reassembled.write(slice);
            }
        }
        assertThat(reassembled.toByteArray()).isEqualTo(videoBytes);

        // 4. 删除视频动态后，meta/thumbnail/hls 全部立即不可访问 (404)
        collaborators.as(1, Role.USER);
        mvc.perform(delete("/api/v1/posts/" + videoPostId)).andExpect(status().isOk());
        collaborators.logout();
        mvc.perform(get("/api/v1/media/" + videoId + "/meta")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/media/" + videoId + "/hls/index.m3u8")).andExpect(status().isNotFound());
    }

    @Test
    void adminMediaStatsAndCleanupEnforceAdminRoleAndRemoveDerivedCaches() throws Exception {
        long expiredId = uploadMedia(new MockMultipartFile("file", "exp.jpg", "image/jpeg", jpegBytes(400)));
        long activeId = uploadMedia(new MockMultipartFile("file", "act.jpg", "image/jpeg", jpegBytes(500)));
        createPost("{\"text\":\"活跃动态\",\"mediaIds\":[" + activeId + "]}");

        // 推进 25 小时，使 expiredId 超时
        clock.advance(Duration.ofHours(25));

        // 匿名或普通用户调用管理接口 -> 401 / 403
        collaborators.logout();
        mvc.perform(get("/api/v1/admin/media/stats")).andExpect(status().isUnauthorized());
        collaborators.as(1, Role.USER);
        mvc.perform(get("/api/v1/admin/media/stats")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/media/cleanup")).andExpect(status().isForbidden());

        // 管理员查看统计并触发一键清理
        collaborators.as(9, Role.ADMIN);
        mvc.perform(get("/api/v1/admin/media/stats"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.pendingCount").value(1))
            .andExpect(jsonPath("$.data.activeCount").value(1))
            .andExpect(jsonPath("$.data.expiredPendingCount").value(1))
            .andExpect(jsonPath("$.data.storageWritable").value(true));

        mvc.perform(post("/api/v1/admin/media/cleanup"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.cleanedCount").value(1))
            .andExpect(jsonPath("$.data.mediaIds[0]").value(expiredId));

        assertThat(mediaRepository.findById(expiredId).orElseThrow().getStatus().name()).isEqualTo("DELETED");
        assertThat(countFilesOnDisk()).isEqualTo(1);
    }

    private static byte[] boxBytes(String type, byte[] payload) {
        ByteBuffer buf = ByteBuffer.allocate(8 + payload.length).order(ByteOrder.BIG_ENDIAN);
        buf.putInt(8 + payload.length);
        buf.put(type.getBytes(StandardCharsets.US_ASCII));
        buf.put(payload);
        return buf.array();
    }

    private static byte[] buildFastStartMp4(int timescale, int durationUnits, int width, int height, int mdatPayloadSize) {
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

        byte[] mdatContent = new byte[mdatPayloadSize];
        for (int i = 0; i < mdatContent.length; i++) {
            mdatContent[i] = (byte) ((i * 17 + 3) & 0xFF);
        }
        byte[] mdat = boxBytes("mdat", mdatContent);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(ftyp);
        out.writeBytes(moov);
        out.writeBytes(mdat);
        return out.toByteArray();
    }

    @Test
    void X03_supportsChunkedResumableMp4UploadThenM02BindRangeMetaAndHlsClosedLoop() throws Exception {
        byte[] videoBytes = buildFastStartMp4(1000, 12500, 1920, 1080, 640);
        byte[] chunk1 = Arrays.copyOfRange(videoBytes, 0, 300);
        byte[] chunk2 = Arrays.copyOfRange(videoBytes, 300, 600);
        byte[] chunk3 = Arrays.copyOfRange(videoBytes, 600, videoBytes.length);

        // 1. 初始化分片上传会话
        String initBody = mvc.perform(post("/api/v1/media/multipart/init")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fileName\":\"../../unsafe/sunset.mp4\",\"mimeType\":\"video/mp4\",\"totalSize\":" + videoBytes.length + ",\"totalParts\":3}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("OK"))
            .andExpect(jsonPath("$.data.uploadId").isNotEmpty())
            .andExpect(jsonPath("$.data.totalParts").value(3))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String uploadId = json.readTree(initBody).path("data").path("uploadId").asText();

        // 2. 分片 1 使用 PUT 裸流上传，分片 2 使用 POST multipart/form-data 上传（兼容小程序 uni.uploadFile）
        mvc.perform(put("/api/v1/media/multipart/" + uploadId + "/parts/1")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(chunk1))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.partNumber").value(1))
            .andExpect(jsonPath("$.data.partSize").value(chunk1.length))
            .andExpect(jsonPath("$.data.uploadedParts.length()").value(1));

        mvc.perform(multipart("/api/v1/media/multipart/" + uploadId + "/parts/2")
                .file(new MockMultipartFile("file", "part2.bin", "application/octet-stream", chunk2)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.partNumber").value(2))
            .andExpect(jsonPath("$.data.uploadedParts[0]").value(1))
            .andExpect(jsonPath("$.data.uploadedParts[1]").value(2))
            .andExpect(jsonPath("$.data.uploadedBytes").value(chunk1.length + chunk2.length));

        // 3. 模拟断线重连查询已上传与缺失分片（同时校验其他用户越权拦截 403）
        collaborators.as(2, Role.USER);
        mvc.perform(get("/api/v1/media/multipart/" + uploadId)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/media/multipart/" + uploadId + "/complete")).andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/media/multipart/" + uploadId)).andExpect(status().isForbidden());
        collaborators.as(1, Role.USER);

        mvc.perform(get("/api/v1/media/multipart/" + uploadId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.uploadedParts.length()").value(2))
            .andExpect(jsonPath("$.data.missingParts.length()").value(1))
            .andExpect(jsonPath("$.data.missingParts[0]").value(3));

        // 分片未齐时提前 complete -> 400 且保留已传分片供继续续传
        mvc.perform(post("/api/v1/media/multipart/" + uploadId + "/complete"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // 4. 续传缺失的分片 3 并提交 complete 合并落盘
        mvc.perform(put("/api/v1/media/multipart/" + uploadId + "/parts/3")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(chunk3))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.uploadedParts.length()").value(3))
            .andExpect(jsonPath("$.data.uploadedBytes").value(videoBytes.length));

        String completeBody = mvc.perform(post("/api/v1/media/multipart/" + uploadId + "/complete"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.type").value("VIDEO"))
            .andExpect(jsonPath("$.data.mimeType").value("video/mp4"))
            .andExpect(jsonPath("$.data.size").value(videoBytes.length))
            .andExpect(jsonPath("$.data.status").value("PENDING"))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long mediaId = json.readTree(completeBody).path("data").path("mediaId").asLong();

        // 验证临时分片目录已清理，仅留 1 个最终媒体文件
        assertThat(Files.exists(mediaStorage.resolveMultipartDir(uploadId))).isFalse();
        assertThat(countFilesOnDisk()).isEqualTo(1);

        // 5. 绑定到 M02 动态后，验证 200/Range 206、MP4 秒开解析 /meta 与 HLS 完整闭环
        createPost("{\"text\":\"大视频分片合拍闭环\",\"mediaIds\":[" + mediaId + "]}");
        collaborators.logout();

        mvc.perform(get("/api/v1/media/" + mediaId + "/content"))
            .andExpect(status().isOk())
            .andExpect(content().bytes(videoBytes));

        mvc.perform(get("/api/v1/media/" + mediaId + "/content")
                .header(HttpHeaders.RANGE, "bytes=100-399"))
            .andExpect(status().isPartialContent())
            .andExpect(content().bytes(Arrays.copyOfRange(videoBytes, 100, 400)));

        mvc.perform(get("/api/v1/media/" + mediaId + "/meta"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.videoInfo.durationSeconds").value(12.5))
            .andExpect(jsonPath("$.data.videoInfo.width").value(1920))
            .andExpect(jsonPath("$.data.videoInfo.height").value(1080))
            .andExpect(jsonPath("$.data.videoInfo.fastStart").value(true))
            .andExpect(jsonPath("$.data.videoInfo.streamMode").value("JAVA_BYTERANGE_HLS"));

        mvc.perform(get("/api/v1/media/" + mediaId + "/hls/index.m3u8"))
            .andExpect(status().isOk())
            .andExpect(content().string(org.hamcrest.Matchers.containsString("#EXT-X-BYTERANGE:")));
    }

    @Test
    void X03_enforcesMultipartSecurityLimitsSpoofRejectionAbortAnd24hCleanup() throws Exception {
        // 1. 初始化超限（5000 > 4096 -> 413）与不支持格式（text/plain -> 415）
        mvc.perform(post("/api/v1/media/multipart/init")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fileName\":\"huge.mp4\",\"mimeType\":\"video/mp4\",\"totalSize\":5000,\"totalParts\":2}"))
            .andExpect(status().isPayloadTooLarge())
            .andExpect(jsonPath("$.code").value("FILE_TOO_LARGE"));

        mvc.perform(post("/api/v1/media/multipart/init")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fileName\":\"evil.txt\",\"mimeType\":\"text/plain\",\"totalSize\":100,\"totalParts\":1}"))
            .andExpect(status().isUnsupportedMediaType())
            .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));

        // 2. 伪造魔数分片在 complete 收口时必须被 415 拒绝并彻底清理临时目录与库记录
        byte[] fakePart1 = "not-an-mp4-header-1".getBytes(StandardCharsets.UTF_8);
        byte[] fakePart2 = "not-an-mp4-header-2".getBytes(StandardCharsets.UTF_8);
        int fakeTotal = fakePart1.length + fakePart2.length;
        String spoofInit = mvc.perform(post("/api/v1/media/multipart/init")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fileName\":\"spoof.mp4\",\"mimeType\":\"video/mp4\",\"totalSize\":" + fakeTotal + ",\"totalParts\":2}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String spoofUploadId = json.readTree(spoofInit).path("data").path("uploadId").asText();

        mvc.perform(put("/api/v1/media/multipart/" + spoofUploadId + "/parts/1")
                .contentType(MediaType.APPLICATION_OCTET_STREAM).content(fakePart1))
            .andExpect(status().isOk());
        mvc.perform(put("/api/v1/media/multipart/" + spoofUploadId + "/parts/2")
                .contentType(MediaType.APPLICATION_OCTET_STREAM).content(fakePart2))
            .andExpect(status().isOk());
        mvc.perform(post("/api/v1/media/multipart/" + spoofUploadId + "/complete"))
            .andExpect(status().isUnsupportedMediaType())
            .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        assertThat(Files.exists(mediaStorage.resolveMultipartDir(spoofUploadId))).isFalse();
        assertThat(mediaRepository.count()).isZero();

        // 3. 主动取消 DELETE 立即清盘，且超时 24h 的弃传分片会话由 cleanupExpiredPending 自动清零
        String abortInit = mvc.perform(post("/api/v1/media/multipart/init")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fileName\":\"abort.mp4\",\"mimeType\":\"video/mp4\",\"totalSize\":100,\"totalParts\":2}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String abortId = json.readTree(abortInit).path("data").path("uploadId").asText();
        mvc.perform(put("/api/v1/media/multipart/" + abortId + "/parts/1")
                .contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[50]))
            .andExpect(status().isOk());
        mvc.perform(delete("/api/v1/media/multipart/" + abortId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.aborted").value(true));
        assertThat(Files.exists(mediaStorage.resolveMultipartDir(abortId))).isFalse();

        String expiredInit = mvc.perform(post("/api/v1/media/multipart/init")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fileName\":\"old.mp4\",\"mimeType\":\"video/mp4\",\"totalSize\":100,\"totalParts\":2}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String expiredUploadId = json.readTree(expiredInit).path("data").path("uploadId").asText();
        mvc.perform(put("/api/v1/media/multipart/" + expiredUploadId + "/parts/1")
                .contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[50]))
            .andExpect(status().isOk());

        clock.advance(Duration.ofHours(23));
        String freshInit = mvc.perform(post("/api/v1/media/multipart/init")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fileName\":\"fresh.mp4\",\"mimeType\":\"video/mp4\",\"totalSize\":100,\"totalParts\":2}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String freshUploadId = json.readTree(freshInit).path("data").path("uploadId").asText();
        mvc.perform(put("/api/v1/media/multipart/" + freshUploadId + "/parts/1")
                .contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[50]))
            .andExpect(status().isOk());

        clock.advance(Duration.ofHours(2));
        mediaService.cleanupExpiredPending();

        assertThat(Files.exists(mediaStorage.resolveMultipartDir(expiredUploadId))).isFalse();
        assertThat(Files.exists(mediaStorage.resolveMultipartDir(freshUploadId))).isTrue();
    }
}
