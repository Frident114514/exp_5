package edu.szu.moments.content;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"moments.model.base-url=", "moments.model.name=",
                "moments.auth.requests-per-second=1000", "moments.auth.burst=1000"})
class ContentHttpIntegrationTest {
    private static final String API = "/api/v1";
    private static final String PASSWORD = "M04-content-test-01";
    private static final String ADMIN_ACCOUNT = "m04_content_test_admin";

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;

    @DynamicPropertySource
    static void configureTestAdmin(DynamicPropertyRegistry properties) {
        properties.add("MOMENTS_ADMIN_ACCOUNT", () -> ADMIN_ACCOUNT);
        properties.add("MOMENTS_ADMIN_PASSWORD", () -> PASSWORD);
        properties.add("MOMENTS_ADMIN_NICKNAME", () -> "M04内容测试管理员");
    }

    @Test
    void adminWordChangesApplyToPostsAndCommentsWithoutWritingBlockedContent() {
        String admin = login(ADMIN_ACCOUNT);
        RegisteredUser owner = register();
        RegisteredUser commenter = register();

        expect(call(HttpMethod.POST, "/admin/sensitive-words", null, Map.of("word", "禁词甲")),
                HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        expect(call(HttpMethod.GET, "/admin/sensitive-words", owner.token(), null),
                HttpStatus.FORBIDDEN, "FORBIDDEN");

        var created = call(HttpMethod.POST, "/admin/sensitive-words", admin,
                Map.of("word", "禁词甲", "enabled", true));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody().path("code").asText()).isEqualTo("OK");
        long wordId = created.getBody().path("data").path("id").asLong();

        expect(call(HttpMethod.POST, "/posts", owner.token(), post("正文含禁词甲")),
                HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
        assertThat(postCount(owner.id())).isZero();

        long postId = call(HttpMethod.POST, "/posts", owner.token(), post("正常动态"))
                .getBody().path("data").path("id").asLong();
        expect(call(HttpMethod.POST, "/posts/" + postId + "/comments", commenter.token(),
                        Map.of("content", "评论含禁词甲")),
                HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
        assertThat(commentCount(postId)).isZero();

        var listed = call(HttpMethod.GET, "/admin/sensitive-words?page=1&pageSize=10", admin, null);
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listed.getBody().path("data").path("total").asLong()).isEqualTo(1);

        var updated = call(HttpMethod.PATCH, "/admin/sensitive-words/" + wordId, admin,
                Map.of("word", "禁词乙"));
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.POST, "/posts", owner.token(), post("旧词禁词甲"))
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        expect(call(HttpMethod.POST, "/posts", owner.token(), post("正文含禁词乙")),
                HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
        expect(call(HttpMethod.POST, "/posts/" + postId + "/comments", commenter.token(),
                        Map.of("content", "评论含禁词乙")),
                HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
        assertThat(commentCount(postId)).isZero();

        var disabled = call(HttpMethod.PATCH, "/admin/sensitive-words/" + wordId + "/status", admin,
                Map.of("enabled", false));
        assertThat(disabled.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.POST, "/posts/" + postId + "/comments", commenter.token(),
                Map.of("content", "评论含禁词乙")).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(commentCount(postId)).isEqualTo(1);

        assertThat(call(HttpMethod.DELETE, "/admin/sensitive-words/" + wordId, admin, null)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.POST, "/posts", owner.token(), post("删除词条后禁词乙"))
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sensitive_words WHERE id=?", Integer.class, wordId))
                .isZero();
    }

    @Test
    void nullSensitiveWordBodiesReturnValidationErrors() {
        String admin = login(ADMIN_ACCOUNT);

        expect(rawJson(HttpMethod.POST, "/admin/sensitive-words", admin, "null"),
                HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
        expect(rawJson(HttpMethod.PATCH, "/admin/sensitive-words/1", admin, "null"),
                HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
    }

    @Test
    void unavailableModelEndpointIsAuthenticatedAndDoesNotBlockNormalPublishing() {
        RegisteredUser user = register();

        expect(call(HttpMethod.POST, "/content/generate", null, Map.of("text", "普通正文")),
                HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        expect(call(HttpMethod.POST, "/content/generate", user.token(), Map.of("text", "普通正文")),
                HttpStatus.SERVICE_UNAVAILABLE, "MODEL_UNAVAILABLE");

        var publication = call(HttpMethod.POST, "/posts", user.token(), post("模型不可用时仍可发布"));
        assertThat(publication.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(postCount(user.id())).isEqualTo(1);
    }

    private RegisteredUser register() {
        String account = "m04_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        var response = call(HttpMethod.POST, "/auth/register", null,
                Map.of("account", account, "password", PASSWORD, "nickname", "内容测试用户"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long id = response.getBody().path("data").path("id").asLong();
        return new RegisteredUser(id, login(account));
    }

    private String login(String account) {
        var response = call(HttpMethod.POST, "/auth/login", null,
                Map.of("account", account, "password", PASSWORD));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody().path("data").path("accessToken").asText();
    }

    private ResponseEntity<JsonNode> call(HttpMethod method, String path, String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) headers.setBearerAuth(token);
        return http.exchange(API + path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> rawJson(HttpMethod method, String path, String token, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) headers.setBearerAuth(token);
        return http.exchange(API + path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private int postCount(long authorId) {
        return db.queryForObject("SELECT COUNT(*) FROM posts WHERE author_id=?", Integer.class, authorId);
    }

    private int commentCount(long postId) {
        return db.queryForObject("SELECT COUNT(*) FROM comments WHERE post_id=?", Integer.class, postId);
    }

    private static Map<String, Object> post(String text) {
        return Map.of("text", text, "mediaIds", java.util.List.of(), "tags", java.util.List.of());
    }

    private static void expect(ResponseEntity<JsonNode> response, HttpStatus status, String code) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().path("code").asText()).isEqualTo(code);
        assertThat(response.getBody().path("data").isNull()).isTrue();
    }

    private record RegisteredUser(long id, String token) {}
}
