package edu.szu.moments.interaction;

import java.time.Instant;
import java.util.*;
import javax.imageio.ImageIO;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import edu.szu.moments.interaction.InteractionModels.CommentImage;
import edu.szu.moments.media.*;
import edu.szu.moments.posts.PostFailure;
import edu.szu.moments.posts.PostModels.MediaStatus;
import edu.szu.moments.posts.PostModels.MediaType;

@Service
public class CommentMediaBinding implements CommentImages, CommentMediaAccess {
    private final MediaRepository media;
    private final MediaStorage storage;
    private final NamedParameterJdbcTemplate db;

    public CommentMediaBinding(MediaRepository media, MediaStorage storage, NamedParameterJdbcTemplate db) {
        this.media = media;
        this.storage = storage;
        this.db = db;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<CommentImage> bind(long actor, long comment, List<Long> ids) {
        Map<Long, MediaEntity> locked = new HashMap<>();
        media.lockByIds(ids).forEach(item -> locked.put(item.getId(), item));
        for (int pos = 0; pos < ids.size(); pos++) {
            var item = locked.get(ids.get(pos));
            if (item == null || !storage.exists(item.getStorageKey())) throw PostFailure.missing();
            if (item.getUploadedBy() != actor) throw PostFailure.forbidden("请使用本人上传的图片");
            if (item.getStatus() != MediaStatus.PENDING || item.getPostId() != null)
                throw PostFailure.conflict("图片已被使用");
            if (item.getType() != MediaType.IMAGE || item.getFileSize() > 10 * 1024 * 1024
                    || !Set.of("image/jpeg", "image/png", "image/webp").contains(item.getMimeType()))
                throw PostFailure.invalid("请选择有效图片");
            var size = dimensions(item);
            item.bindToComment(Instant.now());
            db.getJdbcTemplate().update("""
                INSERT INTO comment_images(media_id,comment_id,position_no,width,height) VALUES (?,?,?,?,?)
                """, item.getId(), comment, pos, size.width(), size.height());
        }
        return load(Set.of(comment)).get(comment);
    }

    private record Size(Integer width, Integer height) {}

    private Size dimensions(MediaEntity item) {
        try (var input = ImageIO.createImageInputStream(storage.resolveSafePath(item.getStorageKey()).toFile())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                if ("image/webp".equals(item.getMimeType())) return new Size(null, null);
                throw PostFailure.invalid("图片无法读取");
            }
            var reader = readers.next();
            try {
                reader.setInput(input);
                return new Size(reader.getWidth(0), reader.getHeight(0));
            } finally {
                reader.dispose();
            }
        } catch (java.io.IOException error) {
            throw PostFailure.invalid("图片无法读取");
        }
    }

    public Map<Long, List<CommentImage>> load(Set<Long> comments) {
        Map<Long, List<CommentImage>> result = new HashMap<>();
        if (comments.isEmpty()) return result;
        db.query("""
            SELECT * FROM comment_images WHERE comment_id IN (:ids) ORDER BY comment_id, position_no
            """, Map.of("ids", comments), rs -> {
                long id = rs.getLong("media_id");
                String path = "/api/v1/media/" + id;
                result.computeIfAbsent(rs.getLong("comment_id"), ignored -> new ArrayList<>())
                    .add(new CommentImage(id, path + "/content", path + "/thumbnail",
                        rs.getObject("width", Integer.class), rs.getObject("height", Integer.class)));
            });
        return result;
    }

    public long visibleParent(long mediaId) {
        return db.getJdbcTemplate().queryForList("""
            SELECT c.post_id FROM comment_images i JOIN comments c ON c.id=i.comment_id
            JOIN users u ON u.id=c.user_id
            WHERE i.media_id=? AND c.status='ACTIVE' AND c.deleted_at IS NULL AND u.status='ACTIVE'
            """, Long.class, mediaId).stream().findFirst().orElseThrow(PostFailure::missing);
    }

    public List<Long> deletedAttachments() {
        return db.getJdbcTemplate().queryForList("""
            SELECT i.media_id FROM comment_images i JOIN media m ON m.id=i.media_id
            JOIN comments c ON c.id=i.comment_id JOIN posts p ON p.id=c.post_id
            WHERE m.status='ACTIVE' AND (c.status='DELETED' OR p.status='DELETED')
            ORDER BY i.media_id LIMIT 200
            """, Long.class);
    }
}
