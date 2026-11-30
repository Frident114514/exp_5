package edu.szu.moments.content;

import static edu.szu.moments.content.ContentModels.*;

import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.api.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/sensitive-words")
public class SensitiveWordAdminController {
    record CreateRequest(String word, Boolean enabled) {}
    record UpdateRequest(String word, Boolean enabled) {}
    record EnabledRequest(Boolean enabled) {}

    private final SensitiveWordService service;

    public SensitiveWordAdminController(SensitiveWordService service) {
        this.service = service;
    }

    @GetMapping
    ApiResponse<SensitiveWordPage> list(@RequestParam(defaultValue = "1") int page,
                                        @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.list(page, pageSize));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<SensitiveWordView> create(@RequestBody(required = false) CreateRequest request) {
        requireBody(request);
        return ApiResponse.ok(service.create(request.word(), request.enabled() == null || request.enabled()));
    }

    @PatchMapping("/{id}")
    ApiResponse<SensitiveWordView> update(@PathVariable long id,
                                          @RequestBody(required = false) UpdateRequest request) {
        requireBody(request);
        return ApiResponse.ok(service.update(id, request.word(), request.enabled()));
    }

    @PatchMapping("/{id}/status")
    ApiResponse<SensitiveWordView> status(@PathVariable long id, @RequestBody EnabledRequest request) {
        if (request == null || request.enabled() == null) {
            throw new edu.szu.moments.api.ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "enabled 必须为布尔值");
        }
        return ApiResponse.ok(service.setEnabled(id, request.enabled()));
    }

    private static void requireBody(Object request) {
        if (request == null) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "请求体须为有效的 JSON 对象");
        }
    }

    @DeleteMapping("/{id}")
    ApiResponse<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ApiResponse.ok(null);
    }
}
