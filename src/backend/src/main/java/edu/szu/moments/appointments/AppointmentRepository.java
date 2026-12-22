package edu.szu.moments.appointments;

import java.time.Instant;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface AppointmentRepository extends JpaRepository<AppointmentEntity, Long> {
    boolean existsByPostId(long postId);

    java.util.Optional<AppointmentEntity> findByPostId(long postId);

    java.util.List<AppointmentEntity> findByPostIdIn(java.util.Collection<Long> postIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AppointmentEntity a where a.id = :id")
    Optional<AppointmentEntity> lockById(@Param("id") long id);

    @Query(value = """
        select a.* from appointments a
        join posts p on p.id = a.post_id and p.status = 'ACTIVE'
        join users u on u.id = a.author_id and u.status = 'ACTIVE'
        where a.publish_at <= :now and a.visibility_status <> 'HIDDEN'
        order by a.created_at desc, a.id desc
        """, countQuery = """
        select count(*) from appointments a
        join posts p on p.id = a.post_id and p.status = 'ACTIVE'
        join users u on u.id = a.author_id and u.status = 'ACTIVE'
        where a.publish_at <= :now and a.visibility_status <> 'HIDDEN'
        """, nativeQuery = true)
    Page<AppointmentEntity> findPublic(@Param("now") Instant now, Pageable pageable);

    @Query(value = """
        select a.* from appointments a
        join posts p on p.id = a.post_id and p.status = 'ACTIVE'
        where a.author_id = :authorId
        order by a.created_at desc, a.id desc
        """, countQuery = "select count(*) from appointments a join posts p on p.id = a.post_id and p.status = 'ACTIVE' where a.author_id = :authorId", nativeQuery = true)
    Page<AppointmentEntity> findMine(@Param("authorId") long authorId, Pageable pageable);

    interface PostPreview {
        Long getPostId();
        String getPostText();
    }

    @Query(value = """
        select p.id as postId, substring(p.text, 1, 120) as postText from posts p
        join users u on u.id = p.author_id and u.status = 'ACTIVE'
        where p.id in (:ids) and p.status = 'ACTIVE'
        """, nativeQuery = true)
    java.util.List<PostPreview> previews(@Param("ids") java.util.Collection<Long> ids);
}
