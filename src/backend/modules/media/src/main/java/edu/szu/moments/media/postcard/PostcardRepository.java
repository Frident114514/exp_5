package edu.szu.moments.media.postcard;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PostcardRepository extends JpaRepository<PostcardEntity, Long> {
    Optional<PostcardEntity> findByUserIdAndWeekStart(long userId, LocalDate weekStart);

    List<PostcardEntity> findByUserIdOrderByWeekStartDesc(long userId);

    /** 删除动态后按来源失效：查找所有可能引用了该动态的 GENERATING/READY 明信片。 */
    List<PostcardEntity> findByUserIdAndStatus(long userId, String status);
}
