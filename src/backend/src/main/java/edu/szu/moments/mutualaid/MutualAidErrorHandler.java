package edu.szu.moments.mutualaid;

import edu.szu.moments.posts.PostFailure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 互助接口的错误映射：复用 M02 的 PostFailure（404 不可见）与模块内 ApiFailure。 */
@RestControllerAdvice(basePackageClasses = HelpRequestController.class)
public class MutualAidErrorHandler {
    private static final Logger LOG = LoggerFactory.getLogger(MutualAidErrorHandler.class);

    @ExceptionHandler(PostFailure.class)
    ResponseEntity<edu.szu.moments.api.ApiResponse<Void>> postFailure(PostFailure failure) {
        return ResponseEntity.status(failure.status())
            .body(edu.szu.moments.api.ApiResponse.error(failure.code(), failure.getMessage()));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<edu.szu.moments.api.ApiResponse<Void>> unexpected(Exception failure) {
        LOG.error("互助接口发生未预期异常", failure);
        return ResponseEntity.internalServerError()
            .body(edu.szu.moments.api.ApiResponse.error("INTERNAL_ERROR", "服务暂时不可用"));
    }
}
