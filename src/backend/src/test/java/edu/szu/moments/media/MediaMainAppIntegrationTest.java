package edu.szu.moments.media;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.List;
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

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.DayOfWeek;
import java.sql.Timestamp;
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
    @Autowired MediaService mediaService;

    @Test
    void multipartVideoCanBeUploadedAndReadThroughMainApp() {
        String account = "m03_parts_" + UUID.randomUUID().toString().substring(0, 8);
        registerAndGetId(account);
        String token = loginToken(account);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        byte[] video = createTestMp4(1500);
        var init = http.postForEntity(API + "/media/multipart/init", new HttpEntity<>(Map.of(
            "fileName", "camera.mp4", "mimeType", "video/mp4", "totalSize", video.length, "totalParts", 2
        ), headers), JsonNode.class);
        assertThat(init.getStatusCode()).isEqualTo(HttpStatus.OK);
        String path = API + "/media/multipart/" + init.getBody().path("data").path("uploadId").asText();
        HttpHeaders binaryHeaders = new HttpHeaders();
        binaryHeaders.setBearerAuth(token);
        binaryHeaders.setContentType(MediaType.APPLICATION_OCTET_STREAM);
        for (int part = 1; part <= 2; part++) {
            byte[] chunk = Arrays.copyOfRange(video, (part - 1) * 750, part * 750);
            var sent = http.exchange(path + "/parts/" + part, HttpMethod.PUT,
                new HttpEntity<>(chunk, binaryHeaders), JsonNode.class);
            assertThat(sent.getStatusCode()).isEqualTo(HttpStatus.OK);
        }
        var completed = http.postForEntity(path + "/complete", authEntity(token), JsonNode.class);
        assertThat(completed.getStatusCode()).isEqualTo(HttpStatus.OK);
        long id = completed.getBody().path("data").path("mediaId").asLong();
        createPost(token, "分片视频验收", id);
        var content = http.getForEntity(API + "/media/" + id + "/content", byte[].class);
        assertThat(content.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(content.getBody()).isEqualTo(video);
    }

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

    private JsonNode request(String token, HttpMethod method, String path, Object body, int expected) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        var res = http.exchange(API + path, method, new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(res.getStatusCode().value()).as(path).isEqualTo(expected);
        return res.getBody().path("data");
    }

    private String newUser() {
        String account = "m04_" + UUID.randomUUID().toString().substring(0, 8);
        registerAndGetId(account);
        return loginToken(account);
    }

    @Test
    void commentImagesAreAtomicOrderedAndPrivateUntilPublished() throws Exception {
        String owner = newUser();
        String reader = newUser();
        byte[] png = createTestPng(32, 24);
        long foreign = uploadFile(owner, "owner.png", MediaType.IMAGE_PNG, png);
        long post = createPost(owner, "图片验收", foreign);
        String path = "/posts/" + post + "/comments";
        long a = uploadFile(reader, "a.png", MediaType.IMAGE_PNG, png);
        long b = uploadFile(reader, "b.png", MediaType.IMAGE_PNG, png);
        long c = uploadFile(reader, "c.png", MediaType.IMAGE_PNG, png);
        long video = uploadFile(reader, "clip.mp4", MediaType.parseMediaType("video/mp4"), createTestMp4(1500));
        String url = API + "/media/" + a;
        assertThat(http.exchange(url + "/content", HttpMethod.GET, authEntity(reader), byte[].class).getStatusCode().value()).isEqualTo(200);
        assertThat(http.exchange(url + "/content", HttpMethod.GET, authEntity(owner), byte[].class).getStatusCode().value()).isEqualTo(404);
        for (var ids : List.of(List.of(a,a), List.of(a,b,c,foreign), List.of(video), List.of("https://example.org"))) {
            request(reader, HttpMethod.POST, path, Map.of("imageIds", ids), 400);
        }
        request(reader, HttpMethod.POST, path, Map.of("imageIds", List.of(a,foreign)), 403);
        assertThat(request(null, HttpMethod.GET, path, null, 200).path("total").asInt()).isZero();
        var input = Map.of("imageIds", List.of(b,a,c), "clientRequestId", "retry");
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var one = pool.submit(() -> request(reader, HttpMethod.POST, path, input, 200));
            var two = pool.submit(() -> request(reader, HttpMethod.POST, path, input, 200));
            assertThat(one.get().path("id")).isEqualTo(two.get().path("id"));
        }
        var page = request(null, HttpMethod.GET, path, null, 200);
        assertThat(page.path("total").asInt()).isOne();
        var comment = page.path("items").get(0);
        assertThat(comment.path("images").get(0).path("id").asLong()).isEqualTo(b);
        assertThat(comment.path("images").get(1).path("width").asInt()).isEqualTo(32);
        assertThat(http.getForObject(url + "/content", byte[].class)).isEqualTo(png);
        mediaService.cleanupExpiredPending();
        assertThat(http.getForObject(url + "/content", byte[].class)).isEqualTo(png);
        request(reader, HttpMethod.POST, path, Map.of("imageIds", List.of(a)), 409);
        request(reader, HttpMethod.POST, path, Map.of("content","不同","clientRequestId","retry"),409);
        String stats = "/users/me/post-stats";
        assertThat(request(owner, HttpMethod.GET, stats, null, 200).path("totalComments").asInt()).isOne();
        request(reader, HttpMethod.DELETE, path + "/" + comment.get("id").asLong(), null, 200);
        assertThat(request(owner, HttpMethod.GET, stats, null, 200).path("totalComments").asInt()).isZero();
        for (String suffix : List.of("/content","/thumbnail")) {
            assertThat(http.getForEntity(url + suffix, byte[].class).getStatusCode().value()).isEqualTo(404);
        }
        mediaService.cleanupExpiredPending();
        assertThat(db.queryForObject("SELECT status FROM media WHERE id=?", String.class, a)).isEqualTo("DELETED");
    }

    @Test
    void privateFootprintGroupsByShanghaiDayAndLimitsTags() throws Exception {
        String url = "/users/me/creation-footprint";
        String owner = newUser();
        String other = newUser();
        request(null, HttpMethod.GET, url, null, 401);
        for (String query : List.of("?userId=1", "?range=DAY", "?range=WEEK&range=ALL")) {
            request(other, HttpMethod.GET, url + query, null, 400);
        }
        long old = request(owner, HttpMethod.POST, "/posts",
            Map.of("text","旧动态","mediaIds",List.of(),"tags",List.of("a","b","c","d","z")),200).path("id").asLong();
        db.update("UPDATE posts SET created_at='2001-01-31 16:00:00' WHERE id=?",old);
        request(owner, HttpMethod.POST, "/posts",
            Map.of("text","新动态","mediaIds",List.of(),"tags",List.of("e","z")),200);
        var empty = request(other,HttpMethod.GET,url,null,200);
        assertThat(empty.path("overview").path("postCount").asInt(-1)).isZero();
        assertThat(empty.at("/interactions/rating/average").isNull()).isTrue();
        assertThat(empty.path("trend").size()).isZero();
        assertThat(empty.at("/overview/textRatio").asDouble(-1)).isZero();
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        for (String range : List.of("WEEK","MONTH")) {
            var recent = request(owner,HttpMethod.GET,url+"?range="+range,null,200);
            assertThat(recent.at("/overview/postCount").asInt()).isOne();
            var start = range.equals("WEEK") ? today.with(java.time.DayOfWeek.MONDAY) : today.withDayOfMonth(1);
            var trend = recent.path("trend");
            assertThat(trend.size()).isEqualTo(range.equals("WEEK") ? 7 : today.lengthOfMonth());
            for (int i = 0; i < trend.size(); i++) {
                var date = start.plusDays(i);
                assertThat(trend.get(i).path("date").asText()).isEqualTo(date.toString());
                assertThat(trend.get(i).path("postCount").asInt(-1)).isEqualTo(date.equals(today) ? 1 : 0);
            }
            assertThat(recent.path("topTags").size()).isEqualTo(2);
        }
        var all = request(owner,HttpMethod.GET,url,null,200);
        assertThat(all).isEqualTo(request(owner,HttpMethod.GET,url+"?range=ALL",null,200));
        assertThat(all.size()).isEqualTo(4);
        assertThat(all.at("/overview/activeDays").asInt()).isEqualTo(2);
        assertThat(all.at("/trend/0/date").asText()).isEqualTo("2001-02");
        assertThat(all.at("/trend/1/date").asText()).isEqualTo("2001-03");
        assertThat(all.at("/trend/1/postCount").asInt(-1)).isZero();
        assertThat(all.path("topTags").size()).isEqualTo(5);
        assertThat(all.at("/topTags/0/name").asText()).isEqualTo("z");
        assertThat(all.at("/topTags/0/postCount").asInt()).isEqualTo(2);
        assertThat(all.at("/topTags/4/name").asText()).isEqualTo("d");
    }

    @Test
    void appointmentFootprintAcrossWeek() throws Exception {
        checkAppointmentBoundary("WEEK", LocalDate.now(ZoneId.of("Asia/Shanghai")).with(DayOfWeek.MONDAY));
    }

    @Test
    void appointmentFootprintAcrossMonth() throws Exception {
        checkAppointmentBoundary("MONTH", LocalDate.now(ZoneId.of("Asia/Shanghai")).withDayOfMonth(1));
    }

    private void checkAppointmentBoundary(String range, LocalDate firstDay) throws Exception {
        String owner = newUser();
        var boundary = firstDay.atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant();
        // Backdated, delayed, previously public and still scheduled, respectively.
        for (long[] offsets : new long[][]{{0,-1}, {-1,0}, {-2,-1}, {0,40L*86400}}) {
            long id = request(owner,HttpMethod.POST,"/posts",
                Map.of("text","预约时间验证","mediaIds",List.of()),200).path("id").asLong();
            db.update("UPDATE posts SET kind='HELP_WANTED',created_at=? WHERE id=?",
                Timestamp.from(boundary.plusSeconds(offsets[0])), id);
            db.update("""
                INSERT INTO appointments(post_id,author_id,kind,publish_at,deadline,capacity,remaining_count,
                    visibility_status,business_status,created_at,updated_at)
                SELECT id,author_id,kind,?,?,2,2,?,'OPEN',created_at,updated_at FROM posts WHERE id=?
                """, Timestamp.from(boundary.plusSeconds(offsets[1])), Timestamp.from(boundary.plusSeconds(50L*86400)),
                offsets[1] > 0 ? "SCHEDULED" : "PUBLIC", id);
        }
        String url = "/users/me/creation-footprint";
        var result = request(owner,HttpMethod.GET,url+"?range="+range,null,200);
        System.out.println("M04 " + range + " " + result);
        if ("WEEK".equals(range)) {
            var card = request(owner,HttpMethod.GET,"/postcards/latest",null,200).path("postcard");
            assertThat(card.path("weekStartDate").asText()).isEqualTo(firstDay.minusWeeks(1).toString());
            assertThat(card.path("postCount").asInt()).isOne();
            System.out.println("M04 postcard " + card.path("weekStartDate") + " count=" + card.path("postCount"));
        }
        assertThat(result.at("/overview/postCount").asInt()).isEqualTo(2);
        assertThat(result.at("/overview/activeDays").asInt()).isOne();
        assertThat(result.at("/trend/0/date").asText()).isEqualTo(firstDay.toString());
        assertThat(result.at("/trend/0/postCount").asInt()).isEqualTo(2);
        var all = request(owner,HttpMethod.GET,url,null,200);
        assertThat(all.at("/overview/postCount").asInt()).isEqualTo(3);
        assertThat(all.at("/overview/activeDays").asInt()).isEqualTo(2);
        if ("MONTH".equals(range)) {
            assertThat(all.at("/trend/0/postCount").asInt()).isOne();
            assertThat(all.at("/trend/1/postCount").asInt()).isEqualTo(2);
        }
    }

    /** 复现合库后的 2+1 多帖首写。先检查首轮，再主动重放，不能用重试掩盖 503。 */
    @Test
    void concurrentFirstLikesOnDifferentPostsMatchStoredRows() throws Exception {
        String owner = newUser();
        var readers = List.of(newUser(), newUser(), newUser());
        long[] posts = new long[2];
        for (int i = 0; i < posts.length; i++) {
            posts[i] = request(owner, HttpMethod.POST, "/posts",
                Map.of("text", "M04 多帖首写 " + i, "mediaIds", List.of()), 200).required("id").asLong();
        }
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(readers.size())) {
            for (int round = 0; round < 2; round++) {
                var barrier = new java.util.concurrent.CyclicBarrier(readers.size());
                var results = new java.util.ArrayList<java.util.concurrent.Future<JsonNode>>();
                for (int i = 0; i < readers.size(); i++) {
                    String token = readers.get(i);
                    String path = "/posts/" + posts[i % posts.length] + "/like";
                    results.add(pool.submit(() -> {
                        barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
                        return request(token, HttpMethod.PUT, path, null, 200);
                    }));
                }
                for (var result : results) {
                    assertThat(result.get(30, java.util.concurrent.TimeUnit.SECONDS).required("active").asBoolean())
                        .isTrue();
                }
                for (int i = 0; i < posts.length; i++) {
                    int expected = i == 0 ? 2 : 1;
                    var detail = request(owner, HttpMethod.GET, "/posts/" + posts[i], null, 200);
                    assertThat(detail.required("likeCount").asInt()).isEqualTo(expected);
                    assertThat(db.queryForObject(
                        "SELECT COUNT(*) FROM post_likes WHERE post_id=? AND active", Integer.class, posts[i]))
                        .isEqualTo(expected);
                    assertThat(db.queryForObject(
                        "SELECT COUNT(DISTINCT user_id) FROM post_likes WHERE post_id=? AND active",
                        Integer.class, posts[i])).isEqualTo(expected);
                }
            }
        }
    }

    @Test
    void firstLikesAndCommentKeysFromDifferentUsersCanBeInsertedTogether() throws Exception {
        String owner = newUser();
        String path = "/posts/" + request(owner, HttpMethod.POST, "/posts",
            Map.of("text", "M04 并发首写", "mediaIds", List.of()), 200).path("id").asLong();
        var readers = List.of(newUser(), newUser(), newUser(), newUser(), newUser());
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(readers.size())) {
            for (int round = 0; round < 2; round++) {
                var barrier = new java.util.concurrent.CyclicBarrier(readers.size());
                var tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
                for (String reader : readers) {
                    tasks.add(executor.submit(() -> {
                        barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
                        request(reader, HttpMethod.PUT, path + "/like", null, 200);
                        barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
                        request(reader, HttpMethod.POST, path + "/comments",
                            Map.of("content", "M04 并发评论", "clientRequestId", "m04-first-write"), 200);
                        return null;
                    }));
                }
                for (var task : tasks) task.get(30, java.util.concurrent.TimeUnit.SECONDS);
                var detail = request(owner, HttpMethod.GET, path, null, 200);
                assertThat(detail.path("likeCount").asInt()).isEqualTo(readers.size());
                assertThat(detail.path("commentCount").asInt()).isEqualTo(readers.size());
            }
        }
    }

    @Test
    void footprintCountsPostsInsteadOfAttachments() throws Exception {
        String owner = newUser();
        long a = uploadFile(owner,"a.png",MediaType.IMAGE_PNG,createTestPng(20,20));
        long b = uploadFile(owner,"b.png",MediaType.IMAGE_PNG,createTestPng(25,25));
        long video = uploadFile(owner,"v.mp4",MediaType.parseMediaType("video/mp4"),createTestMp4(1500));
        createPost(owner,"视频",video);
        request(owner,HttpMethod.POST,"/posts",Map.of("text","多图","mediaIds",List.of(a,b)),200);
        for (int i=0; i<2; i++) {
            request(owner,HttpMethod.POST,"/posts",Map.of("text","文字"+i,"mediaIds",List.of()),200);
        }
        var result = request(owner,HttpMethod.GET,"/users/me/creation-footprint",null,200);
        var overview = result.path("overview");
        assertThat(overview.path("textCount").asInt()).isEqualTo(2);
        assertThat(overview.path("textRatio").asDouble()).isEqualTo(0.5);
        for (String type : List.of("image","video")) {
            assertThat(overview.path(type+"Count").asInt()).isOne();
            assertThat(overview.path(type+"Ratio").asDouble()).isEqualTo(0.25);
        }
        assertThat(result.path("trend").size()).isOne();
        assertThat(result.at("/trend/0/postCount").asInt()).isEqualTo(4);
    }

    @Test
    void weightedStatsExcludeSelfAndRetractWhenHidden() throws Exception {
        String owner = newUser();
        String first = newUser();
        String second = newUser();
        String stats = "/users/me/post-stats";
        request(null, HttpMethod.GET, stats, null, 401);
        request(first, HttpMethod.GET, stats + "?userId=1", null, 400);
        assertThat(request(owner, HttpMethod.GET, stats, null, 200).path("rating").path("average").isNull()).isTrue();
        var body = Map.of("text","累计验证","mediaIds",List.of());
        long a = request(owner,HttpMethod.POST,"/posts",body,200).path("id").asLong();
        long b = request(owner,HttpMethod.POST,"/posts",body,200).path("id").asLong();
        String path = "/posts/" + a;
        request(first,HttpMethod.PUT,path+"/rating",Map.of("score",5),200);
        request(second,HttpMethod.PUT,path+"/rating",Map.of("score",5),200);
        request(first,HttpMethod.PUT,"/posts/"+b+"/rating",Map.of("score",1),200);
        request(first,HttpMethod.PUT,path+"/like",null,200);
        request(first,HttpMethod.PUT,path+"/like",null,200);
        db.update("INSERT INTO ratings(post_id,user_id,score,created_at,updated_at) SELECT id,author_id,1,NOW(),NOW() FROM posts WHERE id=?",a);
        var result = request(owner,HttpMethod.GET,stats,null,200);
        assertThat(result.path("totalLikes").asInt()).isOne();
        assertThat(result.path("ratingCount").asInt()).isEqualTo(3);
        assertThat(result.path("rating").path("average").asDouble()).isEqualTo(3.7);
        String footprint = "/users/me/creation-footprint";
        var received = request(owner,HttpMethod.GET,footprint,null,200).path("interactions");
        assertThat(received.path("rating")).isEqualTo(result.path("rating"));
        assertThat(received.path("totalLikes").asInt()).isOne();
        request(second,HttpMethod.PUT,path+"/rating",Map.of("score",3),200);
        var changed = request(owner,HttpMethod.GET,footprint,null,200);
        assertThat(changed.at("/interactions/rating/average").asDouble()).isEqualTo(3.0);
        assertThat(changed.at("/interactions/rating/count").asInt()).isEqualTo(3);
        request(first,HttpMethod.DELETE,path+"/like",null,200);
        assertThat(request(owner,HttpMethod.GET,stats,null,200).path("totalLikes").asInt()).isZero();
        long image = uploadFile(first, "c.png", MediaType.IMAGE_PNG, createTestPng(20,20));
        request(first,HttpMethod.POST,path+"/comments",Map.of("content","图文","imageIds",List.of(image)),200);
        assertThat(request(owner,HttpMethod.GET,footprint,null,200).at("/interactions/totalComments").asInt()).isOne();
        db.update("UPDATE posts SET kind='HELP_WANTED' WHERE id=?",a);
        assertThat(request(owner,HttpMethod.GET,footprint,null,200).at("/overview/postCount").asInt()).isOne();
        assertThat(request(owner,HttpMethod.GET,stats,null,200).path("ratingCount").asInt()).isOne();
        assertThat(http.getForEntity(API+"/media/"+image+"/content",byte[].class).getStatusCode().value()).isEqualTo(404);
        db.update("UPDATE posts SET kind='NORMAL' WHERE id=?",a);
        request(owner,HttpMethod.DELETE,path,null,200);
        var remaining = request(owner,HttpMethod.GET,footprint,null,200);
        assertThat(remaining.at("/interactions/totalComments").asInt(-1)).isZero();
        assertThat(remaining.at("/interactions/rating/count").asInt()).isOne();
        assertThat(request(owner,HttpMethod.GET,stats,null,200).path("totalComments").asInt()).isZero();
        assertThat(http.getForEntity(API+"/media/"+image+"/content",byte[].class).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void adminRemovalAndDisabledAccountsRevokeCommentMediaAndBadges() throws Exception {
        String adminAccount = "mod_" + UUID.randomUUID().toString().substring(0, 8);
        long adminId = registerAndGetId(adminAccount);
        db.update("UPDATE users SET role='ADMIN' WHERE id=?", adminId);
        String admin = loginToken(adminAccount);
        for (String action : List.of("post", "reader", "owner")) {
            String owner = newUser();
            String reader = newUser();
            long post = request(owner, HttpMethod.POST, "/posts", Map.of("text","回退","mediaIds",List.of()),200)
                .path("id").asLong();
            long image = uploadFile(reader, "test.png", MediaType.IMAGE_PNG, createTestPng(16,16));
            String path = "/posts/" + post + "/comments";
            request(reader, HttpMethod.POST, path, Map.of("imageIds", List.of(image)), 200);
            for (int n = 1; n < 10; n++) {
                request(reader, HttpMethod.POST, path, Map.of("content","评论" + n), 200);
            }
            var stats = request(owner, HttpMethod.GET, "/users/me/post-stats", null, 200);
            assertThat(stats.path("badges").get(0).path("name").asText()).isEqualTo("话题萌芽");
            var last = request(null, HttpMethod.GET, path + "?page=2&pageSize=5", null, 200);
            assertThat(last.path("items").get(4).path("images").get(0).path("id").asLong()).isEqualTo(image);
            String url = API + "/media/" + image;
            assertThat(http.getForEntity(url + "/thumbnail", byte[].class).getStatusCode().value()).isEqualTo(200);
            if (action.equals("post")) {
                request(admin, HttpMethod.DELETE, "/admin/posts/" + post, null, 200);
            } else {
                String target = action.equals("owner") ? owner : reader;
                long id = request(target, HttpMethod.GET, "/users/me", null, 200).path("id").asLong();
                request(admin, HttpMethod.DELETE, "/admin/users/" + id, null, 200);
            }
            for (String suffix : List.of("/content", "/thumbnail")) {
                assertThat(http.getForEntity(url + suffix, byte[].class).getStatusCode().value()).isEqualTo(404);
            }
            if (!action.equals("owner")) {
                var after = request(owner, HttpMethod.GET, "/users/me/post-stats", null, 200);
                assertThat(after.path("totalComments").asInt()).isZero();
                assertThat(after.path("badges").size()).isZero();
            }
        }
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
