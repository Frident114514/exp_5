package edu.szu.moments.appointments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import edu.szu.moments.MomentsApplication;
import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.appointments.AppointmentModels.UpdateRequest;
import edu.szu.moments.auth.UserProfile;
import edu.szu.moments.media.MediaService;
import edu.szu.moments.media.MediaStorage;
import edu.szu.moments.posts.DatabasePublicPostQuery;
import edu.szu.moments.posts.PostFilter;
import edu.szu.moments.posts.PostModels.PostView;
import edu.szu.moments.posts.PostService;
import edu.szu.moments.posts.PublicPostQuery;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/** M06 2026-12-17 关联回归：带媒体预约的公开前隔离、公开后读取、硬条件过滤。 */
@SpringBootTest(classes = MomentsApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "spring.datasource.url=jdbc:h2:mem:m06_regression;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "MOMENTS_ADMIN_ACCOUNT=",
        "MOMENTS_ADMIN_PASSWORD=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "moments.jwt.secret=c2VjcmV0LXNlY3JldC1zZWNyZXQtc2VjcmV0LXNlY3JldC0xMjM0NTY3OA==",
        "moments.media.storage-dir=${java.io.tmpdir}/moments-m06-regression",
        "moments.media.cleanup-enabled=false",
        "moments.search.llm-enabled=false",
        "moments.auth.requests-per-second=1000",
        "moments.auth.burst=1000"
    })
class AppointmentMediaSearchRegressionTest {
    private static final long AUTHOR = 69001L;
    private static final long OPEN_POST = 69101L;
    private static final long FULL_POST = 69102L;
    private static final long EXPIRED_POST = 69103L;
    private static final long CLOSED_POST = 69104L;
    private static final long SCHEDULED_POST = 69105L;
    private static final long OPEN_APPOINTMENT = 69201L;
    private static final long SCHEDULED_APPOINTMENT = 69205L;
    private static final long MEDIA_ID = 69305L;
    private static final String MEDIA_KEY = "2026/12/17/m06-regression.png";
    private static final String TAG = "m06reg";

    @Autowired JdbcTemplate db;
    @Autowired DatabasePublicPostQuery publicQuery;
    @Autowired PostService postService;
    @Autowired MediaService mediaService;
    @Autowired MediaStorage mediaStorage;
    @Autowired AppointmentService appointmentService;

    @Test
    void appointmentMediaIsHiddenUntilPublishAndSearchHardFilterExcludesUnavailableSamples() throws Exception {
        Instant now = Instant.now();
        byte[] bytes = "m06-public-media-sample".getBytes(StandardCharsets.UTF_8);
        Path mediaFile = mediaStorage.resolveSafePath(MEDIA_KEY);
        Files.createDirectories(mediaFile.getParent());
        Files.write(mediaFile, bytes);
        db.update("INSERT INTO tags(id,name) VALUES (?,?)", 69401L, TAG);
        db.update("INSERT INTO users(id,account,password_hash,nickname,role,status,token_version,created_at) "
                + "VALUES (?,?,?,?,?,?,?,?)", AUTHOR, "m06_regression_owner", "not-a-real-hash", "M06回归作者",
            "USER", "ACTIVE", 0, Timestamp.from(now));
        insertPost(OPEN_POST, "预约媒体回归 仍可报名");
        insertPost(FULL_POST, "预约媒体回归 已满员");
        insertPost(EXPIRED_POST, "预约媒体回归 已截止");
        insertPost(CLOSED_POST, "预约媒体回归 已结束");
        insertPost(SCHEDULED_POST, "预约媒体回归 待公开带媒体");
        insertAppointment(OPEN_APPOINTMENT, OPEN_POST, now.minusSeconds(3600), now.plusSeconds(3600),
            "PUBLIC", "OPEN", 2, 0, 2);
        insertAppointment(69202L, FULL_POST, now.minusSeconds(3600), now.plusSeconds(3600),
            "PUBLIC", "FULL", 2, 2, 0);
        insertAppointment(69203L, EXPIRED_POST, now.minusSeconds(7200), now.minusSeconds(60),
            "PUBLIC", "OPEN", 2, 0, 2);
        insertAppointment(69204L, CLOSED_POST, now.minusSeconds(3600), now.plusSeconds(3600),
            "PUBLIC", "CLOSED", 2, 0, 2);
        insertAppointment(SCHEDULED_APPOINTMENT, SCHEDULED_POST, now.plusSeconds(3600), now.plusSeconds(7200),
            "SCHEDULED", "OPEN", 2, 0, 2);
        db.update("INSERT INTO media(id,post_id,uploaded_by,type,mime_type,original_name,file_size,storage_key,status,sort_order,created_at,updated_at) "
                + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)", MEDIA_ID, SCHEDULED_POST, AUTHOR, "IMAGE", "image/png",
            "m06-regression.png", (long) bytes.length, MEDIA_KEY, "ACTIVE", 0, Timestamp.from(now), Timestamp.from(now));

        assertThat(publicQuery.visibleKind(SCHEDULED_POST)).isNull();
        assertThat(ids(authorPosts())).doesNotContain(SCHEDULED_POST);
        assertThat(mediaService.getPublishedSummaries(List.of(MEDIA_ID))).isEmpty();
        assertThatThrownBy(() -> mediaService.readPublishedContent(MEDIA_ID, null)).isInstanceOf(RuntimeException.class);

        var openOnly = postService.feed(PostFilter.parse(null, null, TAG, "预约媒体回归", null,
            "HELP_WANTED", null, null, 1, 50), PublicPostQuery.Order.LATEST, false, true, false, null);
        assertThat(ids(openOnly.items())).contains(OPEN_POST).doesNotContain(FULL_POST, EXPIRED_POST, CLOSED_POST, SCHEDULED_POST);

        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
            new UserProfile(AUTHOR, "m06_regression_owner", "M06回归作者", "USER"), null,
            List.of(new SimpleGrantedAuthority("ROLE_USER"))));
        try {
            assertThatThrownBy(() -> appointmentService.update(SCHEDULED_APPOINTMENT,
                new UpdateRequest(null, null, 0, null, null, null, null))).isInstanceOf(ApiFailure.class);
            assertThat(db.queryForObject("SELECT post_id FROM media WHERE id=?", Long.class, MEDIA_ID)).isEqualTo(SCHEDULED_POST);
            assertThat(db.queryForObject("SELECT status FROM media WHERE id=?", String.class, MEDIA_ID)).isEqualTo("ACTIVE");
        } finally {
            SecurityContextHolder.clearContext();
        }

        db.update("UPDATE appointments SET publish_at=?, visibility_status='PUBLIC' WHERE id=?",
            Timestamp.from(now.minusSeconds(60)), SCHEDULED_APPOINTMENT);
        assertThat(publicQuery.visibleKind(SCHEDULED_POST)).isNotNull();
        assertThat(ids(authorPosts())).contains(SCHEDULED_POST);
        assertThat(mediaService.getPublishedSummaries(List.of(MEDIA_ID))).extracting(s -> s.id()).containsExactly(MEDIA_ID);
        assertThat(mediaService.readPublishedContent(MEDIA_ID, null).content()).isEqualTo(bytes);
    }

    private void insertPost(long id, String text) {
        Instant now = Instant.now();
        db.update("INSERT INTO posts(id,author_id,text,status,kind,aid_status,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)",
            id, AUTHOR, text, "ACTIVE", "HELP_WANTED", null, Timestamp.from(now), Timestamp.from(now));
        db.update("INSERT INTO post_tags(post_id,tag_id) VALUES (?,?)", id, 69401L);
    }

    private void insertAppointment(long id, long postId, Instant publishAt, Instant deadline,
                                   String visibility, String business, int capacity, int approved, int remaining) {
        Instant now = Instant.now();
        db.update("INSERT INTO appointments(id,post_id,author_id,kind,publish_at,deadline,capacity,approved_count,pending_count,"
                + "remaining_count,visibility_status,business_status,condition_version,created_at,updated_at,version) "
                + "VALUES (?,?,?,'HELP_WANTED',?,?,?,?,?,?,?,?,?,?,?,?)",
            id, postId, AUTHOR, Timestamp.from(publishAt), Timestamp.from(deadline), capacity, approved, 0,
            remaining, visibility, business, 1, Timestamp.from(now), Timestamp.from(now), 0);
    }

    private List<PostView> authorPosts() {
        return postService.feed(PostFilter.parse(null, null, TAG, null, AUTHOR, null, null, null, 1, 50),
            PublicPostQuery.Order.LATEST, false, false, false, null).items();
    }

    private static List<Long> ids(List<PostView> posts) {
        return posts.stream().map(PostView::id).toList();
    }
}
