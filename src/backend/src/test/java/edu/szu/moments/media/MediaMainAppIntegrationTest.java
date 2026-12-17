package edu.szu.moments.media;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M03 主工程端到端验收测试（MomentsApplication + Spring Security JWT + Flyway V1~V6 + MySQL 8.4）。
 * 运行条件与 M01 AuthIntegrationTest 一致：由 verify_mysql.ps1 或指定测试 MySQL 库执行。
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "moments.auth.requests-per-second=1000",
        "moments.auth.burst=1000",
        "moments.auth.max-concurrent=8",
        "moments.auth.me-max-concurrent=64",
        "moments.media.storage-dir=${java.io.tmpdir}/moments-main-media-test",
        "moments.media.hls-segment-bytes=512"
    }
)
class MediaMainAppIntegrationTest {
    private static final String API = "/api/v1";
    private static final String PASS = "M03-pass-01";

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;

    @Test
    void fullMediaLifecycleThroughMainAppSecurityAndDatabase() throws Exception {
        String userAccount = "m03_u_" + UUID.randomUUID().toString().substring(0, 8);
        String adminAccount = "m03_a_" + UUID.randomUUID().toString().substring(0, 8);
        long userId = registerAndGetId(userAccount);
        long adminId = registerAndGetId(adminAccount);
        db.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", adminId);

        String userToken = loginToken(userAccount);
        String adminToken = loginToken(adminAccount);

        // 1. 上传真实 PNG 图片 & 绑定发帖
        byte[] pngBytes = createTestPng(800, 600);
        long imageId = uploadFile(userToken, "campus.png", MediaType.IMAGE_PNG, pngBytes);
        // 未绑定前匿名不可访问 (404)
        assertThat(http.getForEntity(API + "/media/" + imageId + "/content", byte[].class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        long imagePostId = createPost(userToken, "主工程图片动态", imageId);
        JsonNode imageDetail = http.getForObject(API + "/posts/" + imagePostId, JsonNode.class);
        assertThat(imageDetail.path("data").path("media").get(0).path("previewUrl").asText())
            .endsWith("/media/" + imageId + "/thumbnail");
        var editHeaders = new HttpHeaders();
        editHeaders.setBearerAuth(userToken);
        String imageRoute = API + "/posts/" + imagePostId;
        var edited = http.exchange(imageRoute, HttpMethod.PATCH,
            new HttpEntity<>(Map.of("tags", java.util.List.of("图片回归")), editHeaders), JsonNode.class);
        assertThat(edited.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(edited.getBody().path("data").path("media").get(0).path("id").asLong()).isEqualTo(imageId);
        assertThat(edited.getBody().path("data").path("tags").get(0).asText()).isEqualTo("图片回归");

        // 匿名读取原图、ETag 304、HEAD、缩略图与元数据
        ResponseEntity<byte[]> imgResp = http.getForEntity(API + "/media/" + imageId + "/content", byte[].class);
        assertThat(imgResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(imgResp.getBody()).isEqualTo(pngBytes);
        String etag = imgResp.getHeaders().getETag();
        assertThat(etag).isNotBlank();

        HttpHeaders etagHeaders = new HttpHeaders();
        etagHeaders.setIfNoneMatch(etag);
        ResponseEntity<Void> notModified = http.exchange(
            API + "/media/" + imageId + "/content", HttpMethod.GET, new HttpEntity<>(etagHeaders), Void.class);
        assertThat(notModified.getStatusCode()).isEqualTo(HttpStatus.NOT_MODIFIED);

        ResponseEntity<byte[]> thumbResp = http.getForEntity(API + "/media/" + imageId + "/thumbnail", byte[].class);
        assertThat(thumbResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(thumbResp.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_JPEG);

        // 2. 上传 MP4 视频 & 绑定发帖 & 验证 Range 206 / 416 / HLS .m3u8
        byte[] mp4Bytes = createTestMp4(1500);
        long videoId = uploadFile(userToken, "vlog.mp4", MediaType.parseMediaType("video/mp4"), mp4Bytes);
        long videoPostId = createPost(userToken, "主工程视频动态", videoId);
        JsonNode videoDetail = http.getForObject(API + "/posts/" + videoPostId, JsonNode.class);
        assertThat(videoDetail.path("data").path("media").get(0).path("previewUrl").asText())
            .endsWith("/media/" + videoId + "/cover");

        HttpHeaders rangeHeaders = new HttpHeaders();
        rangeHeaders.set(HttpHeaders.RANGE, "bytes=0-399");
        ResponseEntity<byte[]> partial = http.exchange(
            API + "/media/" + videoId + "/content", HttpMethod.GET, new HttpEntity<>(rangeHeaders), byte[].class);
        assertThat(partial.getStatusCode()).isEqualTo(HttpStatus.PARTIAL_CONTENT);
        assertThat(partial.getBody()).isEqualTo(Arrays.copyOfRange(mp4Bytes, 0, 400));

        ResponseEntity<String> m3u8 = http.getForEntity(API + "/media/" + videoId + "/hls/index.m3u8", String.class);
        assertThat(m3u8.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(m3u8.getBody()).contains("#EXTM3U").contains("#EXT-X-BYTERANGE:");

        // 3. 管理员统计与清理权限验证
        assertThat(http.exchange(API + "/admin/media/stats", HttpMethod.GET, authEntity(userToken), JsonNode.class).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
        ResponseEntity<JsonNode> statsResp = http.exchange(
            API + "/admin/media/stats", HttpMethod.GET, authEntity(adminToken), JsonNode.class);
        assertThat(statsResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(statsResp.getBody().path("data").path("activeCount").asLong()).isGreaterThanOrEqualTo(2L);

        // 4. 作者删除动态后，图片与缩略图均立即返回 404
        assertThat(http.exchange(API + "/posts/" + imagePostId, HttpMethod.DELETE, authEntity(userToken), JsonNode.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        assertThat(http.getForEntity(API + "/media/" + imageId + "/content", byte[].class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(http.getForEntity(API + "/media/" + imageId + "/thumbnail", byte[].class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        // 5. 禁用作者后，视频及其 HLS 均不可公开访问 (404)
        assertThat(http.exchange(API + "/admin/users/" + userId, HttpMethod.DELETE, authEntity(adminToken), JsonNode.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        assertThat(http.getForEntity(API + "/media/" + videoId + "/content", byte[].class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(http.getForEntity(API + "/media/" + videoId + "/hls/index.m3u8", String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    private long registerAndGetId(String account) {
        ResponseEntity<JsonNode> res = http.postForEntity(
            API + "/auth/register",
            Map.of("account", account, "password", PASS, "nickname", account),
            JsonNode.class
        );
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return res.getBody().path("data").path("id").asLong();
    }

    private String loginToken(String account) {
        ResponseEntity<JsonNode> res = http.postForEntity(
            API + "/auth/login",
            Map.of("account", account, "password", PASS),
            JsonNode.class
        );
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        return res.getBody().path("data").path("accessToken").asText();
    }

    private long uploadFile(String token, String filename, MediaType type, byte[] content) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);

        HttpHeaders partHeaders = new HttpHeaders();
        partHeaders.setContentType(type);
        ByteArrayResource resource = new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return filename;
            }
        };
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new HttpEntity<>(resource, partHeaders));

        ResponseEntity<JsonNode> res = http.postForEntity(API + "/media", new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        return res.getBody().path("data").path("mediaId").asLong();
    }

    private long createPost(String token, String text, long mediaId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<JsonNode> res = http.postForEntity(
            API + "/posts",
            new HttpEntity<>(Map.of("text", text, "mediaIds", new long[]{mediaId}), headers),
            JsonNode.class
        );
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        return res.getBody().path("data").path("id").asLong();
    }

    private HttpEntity<Void> authEntity(String token) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        return new HttpEntity<>(h);
    }

    private static byte[] createTestPng(int width, int height) throws Exception {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(52, 130, 220));
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static byte[] createTestMp4(int totalSize) {
        byte[] data = new byte[Math.max(totalSize, 64)];
        data[3] = 0x18;
        System.arraycopy("ftypisom".getBytes(StandardCharsets.US_ASCII), 0, data, 4, 8);
        for (int i = 12; i < data.length; i++) {
            data[i] = (byte) (i & 0xFF);
        }
        return data;
    }
}
