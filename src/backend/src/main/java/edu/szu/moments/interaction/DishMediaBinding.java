package edu.szu.moments.interaction;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import edu.szu.moments.media.DishMediaAccess;
import edu.szu.moments.posts.PostFailure;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class DishMediaBinding implements DishImages, DishMediaAccess {
    private final JdbcTemplate jdbc;

    public DishMediaBinding(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    // lockAndInspect 已锁定文件。ACTIVE 且 post_id 为空的图片由条目或评论持有。
    public void claim(long actorId, long mediaId, Instant now) {
        int changed = jdbc.update("""
            UPDATE media SET status='ACTIVE',updated_at=?
            WHERE id=? AND uploaded_by=? AND type='IMAGE' AND status='PENDING' AND post_id IS NULL
            AND NOT EXISTS (SELECT 1 FROM campus_entities WHERE image_url=? AND type='DISH')
            """, Timestamp.from(now), mediaId, actorId, path(mediaId));
        if (changed != 1) throw PostFailure.conflict("图片已被使用，请重新上传");
    }

    public void release(long actorId, long entityId, String url, Instant now) {
        // 只释放本条目独占的独立图片，旧版动态和评论的媒体仍按原规则处理。
        if (!url.matches("/api/v1/media/[1-9][0-9]*/content")) return;
        long id = Long.parseLong(url.split("/")[4]);
        jdbc.update("""
            UPDATE media m SET status='PENDING',updated_at=?
            WHERE m.uploaded_by=? AND m.type='IMAGE' AND m.status='ACTIVE' AND m.post_id IS NULL
            AND m.id=?
            AND NOT EXISTS (SELECT 1 FROM comment_images c WHERE c.media_id=m.id)
            AND NOT EXISTS (SELECT 1 FROM campus_entities e WHERE e.image_url=? AND e.id<>?)
            """, Timestamp.from(now), actorId, id, url, entityId);
    }

    @Transactional(readOnly = true)
    public Optional<Boolean> approved(long mediaId, long uploadedBy) {
        return jdbc.queryForList("""
            SELECT status='APPROVED' FROM campus_entities
            WHERE type='DISH' AND submitted_by=? AND image_url=?
            AND NOT EXISTS (SELECT 1 FROM comment_images WHERE media_id=?)
            LIMIT 1
            """, Boolean.class, uploadedBy, path(mediaId), mediaId).stream().findFirst();
    }

    private static String path(long id) { return "/api/v1/media/" + id + "/content"; }
}
