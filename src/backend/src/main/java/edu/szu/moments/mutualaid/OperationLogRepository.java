package edu.szu.moments.mutualaid;

import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OperationLogRepository extends JpaRepository<OperationLogEntity, Long> {
    Page<OperationLogEntity> findByPostIdOrderByCreatedAtDescIdDesc(long postId, Pageable pageable);

    Page<OperationLogEntity> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);
}
