package edu.szu.moments.posts;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"moments.search.llm-enabled=false", "moments.auth.requests-per-second=1000", "moments.auth.burst=1000"})
class WeekThreeFeedIntegrationTest {
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;
    @Autowired DatabasePostPublishRequests publishRequests;
    @Autowired TransactionTemplate transactions;

    record User(long id, String token) {}

    @Test
    void retriesReusePublishedPostAndRejectChangedPayload() throws Exception {
        var author = user();
        String tag = tag();
        var headers = new HttpHeaders();
        headers.setBearerAuth(author.token());
        var body = Map.of("clientRequestId", tag, "text", "重试测试", "tags", List.of(tag));
        var request = new HttpEntity<>(body, headers);
        try (var callers = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<ResponseEntity<JsonNode>> publish =
                () -> http.postForEntity("/api/v1/posts", request, JsonNode.class);
            var actions = callers.invokeAll(List.of(publish, publish));
            var first = actions.get(0).get();
            var second = actions.get(1).get();
            assertThat(first.getStatusCode().value()).isEqualTo(200);
            assertThat(second.getStatusCode().value()).isEqualTo(200);
            assertThat(first.getBody().path("data").path("id").asLong())
                .isPositive().isEqualTo(second.getBody().path("data").path("id").asLong());
        }
        var conflict = http.postForEntity("/api/v1/posts", new HttpEntity<>(
            Map.of("clientRequestId", tag, "text", "不同的正文"), headers), JsonNode.class);
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(get("/posts?tag=" + tag, null, 200).path("total").asInt()).isEqualTo(1);
    }

    @Test
    void replayRejectsStoredJsonWithIncompatibleFieldType() {
        var author = user();
        String requestId = tag();
        long postId = post(author, requestId, "NORMAL");
        var change = new PostChange("JSON 异常路径", List.of(), List.of(), PostEntity.Kind.NORMAL);
        String incompatiblePayload = """
            {"text":"JSON 异常路径","mediaIds":{"unexpected":1},"tags":[],"kind":"NORMAL"}
            """;
        assertThat(db.update("""
            INSERT INTO post_publish_requests(author_id,request_id,post_id,payload)
            VALUES (?,?,?,?)
            """, author.id(), requestId, postId, incompatiblePayload)).isEqualTo(1);

        assertThatThrownBy(() -> transactions.execute(
            status -> publishRequests.replay(author.id(), requestId, change)))
            .isInstanceOf(InvalidDataAccessApiUsageException.class)
            .satisfies(failure -> assertThat(failure.getCause())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Invalid stored post publish request")
                .hasCauseInstanceOf(JsonProcessingException.class));

        assertThat(db.queryForMap("""
            SELECT post_id AS postId, JSON_TYPE(JSON_EXTRACT(payload, '$.mediaIds')) AS mediaIdsType
            FROM post_publish_requests WHERE author_id=? AND request_id=?
            """, author.id(), requestId))
            .containsEntry("postId", postId)
            .containsEntry("mediaIdsType", "OBJECT");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM posts WHERE author_id=?", Long.class, author.id()))
            .isEqualTo(1L);
    }

    @Test
    void firstInterestIsImmediateAndSubsequentEditsWaitForNextWeek() {
        var viewer = user();
        var photographer = user();
        var coder = user();
        String tag = tag();
        long photo = publish(photographer, "NORMAL", tag, "摄影");
        long code = publish(coder, "NORMAL", tag, "编程");
        String route = "/posts?sort=RECOMMENDED&tag=" + tag;
        assertThat(ids(get(route, viewer.token(), 200))).containsExactly(code, photo);
        var headers = new HttpHeaders();
        headers.setBearerAuth(viewer.token());
        for (String interest : List.of("摄影摄像", "编程开发")) {
            Long interestId = db.queryForObject("SELECT id FROM interest_catalog WHERE name=?", Long.class, interest);
            var saved = http.exchange("/api/v1/users/me/interests", HttpMethod.PUT,
                new HttpEntity<>(Map.of("tagIds", List.of(interestId)), headers), JsonNode.class);
            assertThat(saved.getStatusCode().value()).isEqualTo(200);
            assertThat(ids(get(route, viewer.token(), 200))).containsExactly(photo, code);
        }
        db.update("UPDATE post_feed_interest_snapshots SET week_start=DATE_SUB(week_start, INTERVAL 7 DAY) WHERE user_id=?",
            viewer.id());
        assertThat(ids(get(route, viewer.token(), 200))).containsExactly(code, photo);
    }

    @Test
    void recommendedFeedExcludesViewerBeforeCountingAndPaging() {
        var viewer = user();
        String tag = tag();
        long older = post(user(), tag, "NORMAL");
        long newer = post(user(), tag, "NORMAL");
        long own = post(viewer, tag, "NORMAL");
        String query = "/posts?tag=" + tag;
        String recommended = query + "&sort=RECOMMENDED&pageSize=1";
        var first = get(recommended, viewer.token(), 200);
        assertThat(first.path("total").asInt()).isEqualTo(2);
        assertThat(ids(first)).containsExactly(newer);
        assertThat(ids(get(recommended + "&page=2", viewer.token(), 200))).containsExactly(older);
        assertThat(ids(get(recommended + "&page=3", viewer.token(), 200))).isEmpty();
        assertThat(ids(get(query + "&sort=LATEST", viewer.token(), 200))).contains(own);
        assertThat(ids(get(query + "&sort=RECOMMENDED", null, 200))).contains(own);
    }

    @Test
    void recommendationPaginatesBeyondTwoHundredAndReflectsDeletions() {
        var author = user();
        String tag = tag();
        long first = post(author, tag, "NORMAL");
        long tagId = db.queryForObject("SELECT id FROM tags WHERE name=?", Long.class, tag);
        var batch = java.util.stream.IntStream.range(0, 204).mapToObj(i -> new Object[]{author.id(), tag}).toList();
        db.batchUpdate("INSERT INTO posts(author_id,text,created_at,updated_at) VALUES (?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))", batch);
        db.update("INSERT INTO post_tags(post_id,tag_id) SELECT id,? FROM posts WHERE author_id=? AND id<>?",
            tagId, author.id(), first);
        String feed = "/posts?sort=RECOMMENDED&tag=" + tag + "&pageSize=50&page=5";
        var page = get(feed, null, 200);
        assertThat(page.path("total").asInt()).isEqualTo(205);
        assertThat(ids(page)).hasSize(5).last().isEqualTo(first);
        var headers = new HttpHeaders();
        headers.setBearerAuth(author.token());
        assertThat(http.exchange("/api/v1/posts/" + first, HttpMethod.DELETE,
            new HttpEntity<>(headers), JsonNode.class).getStatusCode().value()).isEqualTo(200);
        var refreshed = get(feed, null, 200);
        assertThat(refreshed.path("total").asInt()).isEqualTo(204);
        assertThat(ids(refreshed)).hasSize(4).doesNotContain(first);
    }

    @Test
    void authorPageFiltersStatusBeforePaginationAndAdminDeletionIsImmediate() {
        var author = user();
        var other = user();
        var admin = user("ADMIN");
        String tag = tag();
        long ordinary = post(author, tag, "NORMAL");
        long open = post(author, tag, "HELP_WANTED");
        long full = post(author, tag, "HELP_WANTED");
        long expired = post(author, tag, "HELP_WANTED");
        long hidden = post(author, tag, "HELP_WANTED");
        long lost = post(author, tag, "LOST_FOUND");
        long help = post(author, tag, "HELP");
        long otherPost = post(other, tag, "NORMAL");
        appointment(author.id(), open, "PUBLIC", -3600, 3600, "OPEN", 2);
        appointment(author.id(), full, "PUBLIC", -3600, 3600, "OPEN", 0);
        appointment(author.id(), expired, "PUBLIC", -7200, -3600, "OPEN", 2);
        appointment(author.id(), hidden, "SCHEDULED", 3600, 7200, "OPEN", 2);
        appointment(author.id(), lost, "PUBLIC", -7200, -3600, "OPEN", 2);
        db.update("UPDATE appointments SET kind='LOST_FOUND' WHERE post_id=?", lost);
        String own = "/users/" + author.id() + "/posts?tag=" + tag;
        String combined = own + "&sort=HOT&kind=HELP_WANTED";
        assertThat(ids(get(combined + "&businessStatus=OPEN&pageSize=1", null, 200))).containsExactly(open);
        assertThat(ids(get(combined + "&businessStatus=FULL", null, 200))).containsExactly(full);
        var ended = get(combined + "&businessStatus=ENDED", null, 200);
        assertThat(ended.path("total").asInt()).isEqualTo(1);
        assertThat(ended.path("items").get(0).path("businessStatus").asText()).isEqualTo("DEADLINE_PASSED");
        assertThat(ids(ended)).containsExactly(expired);
        assertThat(ids(get(own + "&kind=LOST_FOUND&businessStatus=OPEN", null, 200))).containsExactly(lost);
        assertThat(ids(get(own + "&kind=HELP&businessStatus=UNRESOLVED", null, 200))).containsExactly(help);
        get(own + "&kind=NORMAL&businessStatus=FULL", null, 400);
        var authorPage = get(own, null, 200);
        assertThat(ids(authorPage)).containsExactly(help, lost, expired, full, open, ordinary).doesNotContain(hidden, otherPost);
        var headers = new HttpHeaders();
        headers.setBearerAuth(admin.token());
        assertThat(http.exchange("/api/v1/admin/posts/" + open, HttpMethod.DELETE,
            new HttpEntity<>(headers), JsonNode.class).getStatusCode().value()).isEqualTo(200);
        assertThat(get(combined + "&businessStatus=OPEN", null, 200).path("total").asInt()).isZero();
        get("/posts/" + open, null, 404);
        assertThat(ids(get("/posts?tag=" + tag + "&sort=HOT", null, 200))).doesNotContain(open, hidden);
    }

    @Test
    void weeklyHeatAndRecommendationExcludePreviousWeek() {
        var viewer = user();
        var author = user();
        var other = user();
        String tag = tag();
        String currentInterest = tag(), priorInterest = tag();
        publish(viewer, "NORMAL", currentInterest);
        long oldSignal = publish(viewer, "NORMAL", priorInterest);
        Instant start = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
            .with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
            .atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant();
        db.update("UPDATE posts SET created_at=? WHERE id=?", java.sql.Timestamp.from(start.minusSeconds(1)), oldSignal);
        long match = publish(author, "NORMAL", tag, currentInterest);
        long oldMatch = publish(other, "NORMAL", tag, priorInterest);
        var headers = new HttpHeaders();
        headers.setBearerAuth(viewer.token());
        for (long target : List.of(match, oldMatch)) {
            assertThat(http.exchange("/api/v1/posts/" + target + "/rating", HttpMethod.PUT,
                new HttpEntity<>(Map.of("score", 5), headers), JsonNode.class).getStatusCode().value()).isEqualTo(200);
        }
        db.update("UPDATE ratings SET updated_at=IF(post_id=?, ?, ?) WHERE user_id=? AND post_id IN (?,?)",
            match, java.sql.Timestamp.from(start), java.sql.Timestamp.from(start.minusSeconds(1)),
            viewer.id(), match, oldMatch);
        String feed = "/posts?tag=" + tag;
        assertThat(ids(get(feed + "&sort=HOT", null, 200))).containsExactly(match, oldMatch);
        assertThat(ids(get(feed + "&sort=RECOMMENDED", viewer.token(), 200))).containsExactly(match, oldMatch);
    }

    @Test
    void isolatedDemoBatchSupportsFortyPostsAndStableTagPagination() {
        var accounts = new ArrayList<User>();
        for (int index = 0; index < 12; index++) accounts.add(user("USER", "验收同学"));
        var admin = user("ADMIN");
        String batch = tag();
        var expected = new ArrayList<Long>();
        for (int index = 0; index < 40; index++) {
            var author = accounts.get(index % accounts.size());
            expected.add(publishText(author, "NORMAL", batch + " · 验收 " + index
                + "\n校园生活🌟 " + "longEnglishWord".repeat(index + 1), batch, index % 2 == 0 ? "偶数样本" : "奇数样本"));
        }
        var pageOne = get("/posts?tag=" + batch + "&pageSize=20", null, 200);
        var pageTwo = get("/posts?tag=" + batch + "&pageSize=20&page=2", null, 200);
        assertThat(pageOne.path("total").asInt()).isEqualTo(40);
        var combined = new ArrayList<>(ids(pageOne));
        combined.addAll(ids(pageTwo));
        assertThat(combined).containsExactlyElementsOf(expected.reversed());
        assertThat(get("/admin/posts?tag=" + batch, admin.token(), 200).path("total").asInt()).isEqualTo(40);
    }

    @Test
    void adminListReturnsAppointmentSummaryWithoutChangingPublicPosts() {
        var author = user();
        var admin = user("ADMIN");
        String tag = tag();
        long open = post(author, tag, "HELP_WANTED");
        long full = post(author, tag, "HELP_WANTED");
        long ordinary = post(author, tag, "NORMAL");
        Instant publishAt = Instant.parse("2026-12-08T08:00:00Z");
        createAppointment(author, open, publishAt, 201);
        createAppointment(author, full, publishAt, 201);
        db.update("UPDATE appointments SET approved_count=capacity, remaining_count=0, business_status='FULL' WHERE post_id=?", full);

        String route = "/admin/posts?tag=" + tag + "&pageSize=2";
        get(route, author.token(), 403);
        var firstPage = get(route, admin.token(), 200);
        assertThat(firstPage.path("total").asLong()).isEqualTo(3);
        assertThat(ids(firstPage)).containsExactly(ordinary, full);
        var noAppointment = firstPage.path("items").get(0);
        for (String field : List.of("publishAt", "deadline", "capacity", "remainingCount")) {
            assertThat(noAppointment.path(field).isNull()).as(field).isTrue();
            assertThat(get("/posts/" + open, null, 200).has(field)).as(field).isFalse();
        }
        assertThat(noAppointment.path("author").path("id").asLong()).isEqualTo(author.id());
        assertThat(firstPage.path("items").get(1).path("remainingCount").asInt(-1)).isZero();

        var next = get(route + "&page=2", admin.token(), 200);
        assertThat(ids(next)).containsExactly(open);
        var item = next.path("items").get(0);
        assertThat(item.path("publishAt").asText()).isEqualTo(publishAt.toString());
        assertThat(item.path("deadline").asText()).isEqualTo(publishAt.plusSeconds(7200).toString());
        assertThat(item.path("capacity").asInt()).isEqualTo(2);
        assertThat(item.path("remainingCount").asInt()).isEqualTo(2);
    }

    @Test
    void latestAndHotUseStableDatabasePagesAndFilterBeforeCounting() {
        var first = user();
        var reader = user();
        String tag = tag();
        long hot = post(first, tag, "NORMAL");
        long latest = post(reader, tag, "NORMAL");
        db.update("INSERT INTO ratings(post_id,user_id,score,created_at,updated_at) VALUES (?,?,5,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",
            hot, reader.id());
        db.update("UPDATE posts SET created_at='2026-12-05 05:00:00' WHERE id IN (?,?)", hot, latest);
        String query = "/posts?tag=" + tag + "&kind=NORMAL&from=2026-12-05&to=2026-12-05&pageSize=1";
        assertThat(ids(get(query + "&sort=LATEST", null, 200))).containsExactly(latest);
        var hotPage = get(query + "&sort=HOT", null, 200);
        assertThat(ids(hotPage)).containsExactly(hot);
        assertThat(hotPage.path("total").asLong()).isEqualTo(2);
        assertThat(ids(get(query + "&sort=HOT&page=2", null, 200))).containsExactly(latest);
        get(query + "&sort=UNKNOWN", null, 400);
    }

    @Test
    void recommendationUsesInterestAndOwnTagsThenDiversifiesAndFriendRemovalIsImmediate() {
        var viewer = user();
        var friend = user();
        var other = user();
        String tag = tag();
        db.update("INSERT INTO user_interests(user_id,interest_id) VALUES (?,9)", viewer.id());
        publish(viewer, "NORMAL", tag(), "自定义动手标签");
        long friendPost = publish(friend, "NORMAL", tag, "摄影");
        long secondFriend = publish(friend, "NORMAL", tag, "摄影");
        long recentMatch = publish(other, "NORMAL", tag, "自定义动手标签");
        long fallback = post(other, tag, "NORMAL");
        long low = Math.min(viewer.id(), friend.id()), high = Math.max(viewer.id(), friend.id());
        db.update("INSERT INTO friendships(user_low,user_high,created_at) VALUES (?,?,UTC_TIMESTAMP(6))", low, high);
        String query = "/posts?tag=" + tag;
        assertThat(ids(get(query + "&sort=RECOMMENDED", viewer.token(), 200)))
            .containsExactly(secondFriend, recentMatch, friendPost, fallback);
        assertThat(ids(get(query + "&friendsOnly=true&pageSize=1&page=2", viewer.token(), 200))).containsExactly(friendPost);
        get(query + "&friendsOnly=true", null, 401);
        db.update("DELETE FROM friendships WHERE user_low=? AND user_high=?", low, high);
        var empty = get(query + "&friendsOnly=true", viewer.token(), 200);
        assertThat(empty.path("total").asLong()).isZero();
        assertThat(ids(empty)).isEmpty();
    }

    @Test
    void scheduledAppointmentMustStartFromAnUnpublishedPost() {
        var author = user();
        String tag = tag();
        long draft = post(author, tag, "HELP_WANTED");
        long ordinary = post(author, tag, "NORMAL");
        Instant start = Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        long appointment = createAppointment(author, draft, start, 201).path("id").asLong();
        createAppointment(author, ordinary, start, 409);
        get("/appointments/" + appointment, null, 404);
        assertThat(get("/appointments/" + appointment, author.token(), 200)
            .path("visibilityStatus").asText()).isEqualTo("SCHEDULED");
        get("/posts/" + draft, author.token(), 404);
        assertThat(ids(get("/posts?tag=" + tag, null, 200))).containsExactly(ordinary);
        var stored = db.queryForObject("SELECT publish_at FROM appointments WHERE id=?",
            (rs, row) -> rs.getObject(1, java.time.LocalDateTime.class), appointment);
        System.out.println("M04 db=" + stored + " instant=" + start + " session="
            + db.queryForObject("SELECT @@session.time_zone", String.class));
        assertThat(stored.toInstant(java.time.ZoneOffset.UTC)).isEqualTo(start);
        assertThat(db.queryForObject("SELECT publish_at FROM appointments WHERE id=?",
            java.sql.Timestamp.class, appointment).toInstant()).isEqualTo(start);
        assertPublicEntrances(author, draft, tag, false);
        // Move only the isolated fixture to its release time. Leave visibility_status scheduled.
        db.update("UPDATE appointments SET publish_at=UTC_TIMESTAMP(6) WHERE id=?", appointment);
        assertPublicEntrances(author, draft, tag, true);
    }

    private void assertPublicEntrances(User author, long post, String tag, boolean expected) {
        get("/posts/" + post, null, expected ? 200 : 404);
        for (String path : List.of("/posts", "/users/" + author.id() + "/posts")) {
            assertThat(ids(get(path + "?tag=" + tag, null, 200)).contains(post)).as(path).isEqualTo(expected);
        }
        var search = http.postForEntity("/api/v1/search/natural",
            Map.of("query", tag, "targetTypes", List.of("POST")), JsonNode.class);
        assertThat(search.getStatusCode().value()).isEqualTo(200);
        var found = new ArrayList<Long>();
        search.getBody().path("data").path("items").forEach(item -> found.add(item.path("targetId").asLong()));
        assertThat(found.contains(post)).isEqualTo(expected);
        var stats = get("/users/me/creation-footprint?range=ALL", author.token(), 200);
        assertThat(stats.at("/overview/postCount").asInt()).isEqualTo(expected ? 2 : 1);
        System.out.println("M04 release=" + expected + " overview=" + stats.path("overview"));
    }

    @Test
    void visibilityAndParticipationAgreeAcrossPublicEntrances() {
        var author = user();
        var disabled = user();
        String tag = tag();
        long open = post(author, tag, "HELP_WANTED");
        long scheduled = post(author, tag, "HELP_WANTED");
        long hidden = post(author, tag, "HELP_WANTED");
        long expired = post(author, tag, "HELP_WANTED");
        long full = post(author, tag, "HELP_WANTED");
        long draft = post(author, tag, "HELP_WANTED");
        long help = post(author, tag, "HELP");
        long resolved = post(author, tag, "HELP");
        long disabledPost = post(disabled, tag, "NORMAL");
        long deleted = post(author, tag, "NORMAL");
        appointment(author.id(), open, "PUBLIC", -3600, 3600, "OPEN", 2);
        appointment(author.id(), scheduled, "SCHEDULED", 3600, 7200, "OPEN", 2);
        appointment(author.id(), hidden, "HIDDEN", -3600, 3600, "OPEN", 2);
        appointment(author.id(), expired, "PUBLIC", -7200, -3600, "OPEN", 2);
        appointment(author.id(), full, "PUBLIC", -3600, 3600, "FULL", 0);
        db.update("UPDATE users SET status='DISABLED' WHERE id=?", disabled.id());
        db.update("UPDATE posts SET status='DELETED' WHERE id=?", deleted);
        db.update("UPDATE posts SET aid_status='RESOLVED' WHERE id=?", resolved);
        String query = "/posts?tag=" + tag;
        assertThat(ids(get(query + "&sort=HOT", null, 200))).containsExactly(resolved, help, full, expired, open);
        assertThat(ids(get(query + "&pendingParticipation=true", null, 200))).containsExactly(open);
        assertThat(ids(get(query + "&unresolved=true", null, 200))).containsExactly(help);
        assertThat(ids(get(query + "&unresolved=true&pendingParticipation=true", null, 200))).isEmpty();
        for (long id : List.of(scheduled, hidden, draft, disabledPost, deleted)) {
            get("/posts/" + id, null, 404);
            get("/posts/" + id + "/comments", null, 404);
            get("/mutual-aid/posts/" + id, null, 404);
        }
        assertThat(get("/posts/" + open, null, 200).path("kind").asText()).isEqualTo("HELP_WANTED");
        var search = http.postForEntity("/api/v1/search/natural", Map.of("query", tag, "targetTypes", List.of("POST")), JsonNode.class);
        assertThat(search.getStatusCode().value()).isEqualTo(200);
        var results = new ArrayList<Long>();
        search.getBody().path("data").path("items").forEach(item -> results.add(item.path("targetId").asLong()));
        assertThat(results).containsExactlyInAnyOrder(open, expired, full, help, resolved);
    }

    private String tag() { return "w3" + UUID.randomUUID().toString().substring(0, 8); }

    private User user() {
        return user("USER");
    }

    private User user(String role) {
        return user(role, null);
    }

    private User user(String role, String nickname) {
        String account = "m02_" + tag();
        String password = "WeekThree-fixture-1";
        var registered = http.postForEntity("/api/v1/auth/register",
            Map.of("account", account, "nickname", nickname == null ? account : nickname, "password", password), JsonNode.class);
        assertThat(registered.getStatusCode().value()).isEqualTo(201);
        long id = registered.getBody().path("data").path("id").asLong();
        if ("ADMIN".equals(role)) db.update("UPDATE users SET role='ADMIN' WHERE id=?", id);
        var login = http.postForEntity("/api/v1/auth/login", Map.of("account", account, "password", password), JsonNode.class);
        assertThat(login.getStatusCode().value()).isEqualTo(200);
        return new User(id,
            login.getBody().path("data").path("accessToken").asText());
    }

    private long post(User user, String tag, String kind) { return publish(user, kind, tag); }

    private JsonNode createAppointment(User author, long post, Instant start, int status) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(author.token());
        var response = http.postForEntity("/api/v1/appointments", new HttpEntity<>(Map.of(
            "postId", post, "kind", "HELP_WANTED", "publishAt", start.toString(),
            "deadline", start.plusSeconds(7200).toString(), "capacity", 2), headers), JsonNode.class);
        assertThat(response.getStatusCode().value()).withFailMessage("%s", response.getBody()).isEqualTo(status);
        return response.getBody().path("data");
    }

    private long publish(User user, String kind, String... tags) {
        return publishText(user, kind, tags[0] + " 校园联调样例", tags);
    }

    private long publishText(User user, String kind, String text, String... tags) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(user.token());
        var result = http.postForEntity("/api/v1/posts", new HttpEntity<>(
            Map.of("text", text, "tags", tags, "kind", kind), headers), JsonNode.class);
        assertThat(result.getStatusCode().value()).withFailMessage("%s", result.getBody()).isEqualTo(200);
        return result.getBody().path("data").path("id").asLong();
    }

    private void appointment(long author, long post, String visibility, int start, int end, String status, int remaining) {
        db.update("""
            INSERT INTO appointments(post_id,author_id,kind,publish_at,deadline,capacity,remaining_count,
              visibility_status,business_status,created_at,updated_at)
            VALUES (?,?,'HELP_WANTED',TIMESTAMPADD(SECOND,?,UTC_TIMESTAMP(6)),
              TIMESTAMPADD(SECOND,?,UTC_TIMESTAMP(6)),2,?,?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
            """, post, author, start, end, remaining, visibility, status);
    }

    private JsonNode get(String path, String token, int status) {
        var headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        var result = http.exchange("/api/v1" + path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(result.getStatusCode().value()).withFailMessage("%s: %s", path, result.getBody()).isEqualTo(status);
        return result.getBody().path("data");
    }

    private List<Long> ids(JsonNode data) {
        var ids = new ArrayList<Long>();
        data.path("items").forEach(item -> ids.add(item.path("id").asLong()));
        return ids;
    }
}
