package edu.szu.moments.mutualaid;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface HelpRequestRepository extends JpaRepository<HelpRequestEntity, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from HelpRequestEntity h where h.postId = :postId")
    Optional<HelpRequestEntity> lockByPostId(@Param("postId") long postId);

    List<HelpRequestEntity> findByPostIdIn(Collection<Long> postIds);
}
