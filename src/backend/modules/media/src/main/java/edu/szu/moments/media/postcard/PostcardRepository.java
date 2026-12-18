package edu.szu.moments.media.postcard;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface PostcardRepository extends JpaRepository<PostcardEntity, Long> {
    Optional<PostcardEntity> findByUserIdAndWeekStart(long userId, LocalDate weekStart);

    List<PostcardEntity> findByUserIdOrderByWeekStartDesc(long userId);

    /** 删除动态后按来源失效：查找所有可能引用了该动态的 GENERATING/READY 明信片。 */
    List<PostcardEntity> findByUserIdAndStatus(long userId, String status);

    /**
     * 原子取得“失效重算”资格：只允许一次 READY→GENERATING 状态迁移。
     * 并发请求读到同一份失效快照时，只有一个请求能迁移成功并调用模型，其余返回当前持久化状态。
     */
    @Modifying
    @Transactional
    @Query("UPDATE MemoryPostcard p SET p.status = 'GENERATING', p.title = :title, p.body = '', "
        + "p.postCount = 0, p.topTags = null, p.backgroundUrl = null, p.sourcePostIds = null, "
        + "p.readAt = null, p.updatedAt = :now "
        + "WHERE p.id = :id AND p.status = 'READY' AND p.updatedAt = :expectedUpdatedAt")
    int claimReadyForRegeneration(@Param("id") long id,
                                  @Param("title") String title,
                                  @Param("now") Instant now,
                                  @Param("expectedUpdatedAt") Instant expectedUpdatedAt);

    /**
     * 原子接管超时遗留的 GENERATING（上次生成异常中断）：仅当 updated_at 仍不晚于 staleBefore 时成功，
     * 保证同一“用户＋自然周”最多一个请求重试生成。
     */
    @Modifying
    @Transactional
    @Query("UPDATE MemoryPostcard p SET p.updatedAt = :now "
        + "WHERE p.id = :id AND p.status = 'GENERATING' AND p.updatedAt <= :staleBefore")
    int reclaimStaleGeneration(@Param("id") long id,
                               @Param("now") Instant now,
                               @Param("staleBefore") Instant staleBefore);
}
