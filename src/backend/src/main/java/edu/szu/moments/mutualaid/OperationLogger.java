package edu.szu.moments.mutualaid;

import java.time.Instant;

import org.springframework.stereotype.Component;

/** 与状态变更同事务写入，失败会整体回滚；只追加。 */
@Component
public class OperationLogger {
    private final OperationLogRepository logs;

    public OperationLogger(OperationLogRepository logs) {
        this.logs = logs;
    }

    public void record(long postId, long actorId, String action, String fromStatus, String toStatus,
                       String detail, Instant now) {
        logs.save(new OperationLogEntity(postId, actorId, action, fromStatus, toStatus, trim(detail), now));
    }

    public org.springframework.data.domain.Page<OperationLogEntity> findAll(
            org.springframework.data.domain.Pageable pageable) {
        return logs.findAllByOrderByCreatedAtDescIdDesc(pageable);
    }

    public org.springframework.data.domain.Page<OperationLogEntity> findByPostId(
            long postId, org.springframework.data.domain.Pageable pageable) {
        return logs.findByPostIdOrderByCreatedAtDescIdDesc(postId, pageable);
    }

    private static String trim(String detail) {
        if (detail == null) {
            return null;
        }
        String value = detail.strip();
        if (value.isEmpty()) {
            return null;
        }
        return value.codePointCount(0, value.length()) > 500
            ? value.substring(0, value.offsetByCodePoints(0, 500))
            : value;
    }
}
