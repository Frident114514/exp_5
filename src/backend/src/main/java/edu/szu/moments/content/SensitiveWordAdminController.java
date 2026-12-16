package edu.szu.moments.content;

import static edu.szu.moments.content.ContentModels.*;

import com.fasterxml.jackson.databind.JsonNode;
import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.api.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/sensitive-words")
public class SensitiveWordAdminController {
    private static void validate(JsonNode body, boolean statusOnly) {
        if (body == null || !body.isObject() || body.isEmpty()
                || body.size() != (body.has("word") ? 1 : 0) + (body.has("enabled") ? 1 : 0)
                || (body.has("word") && (statusOnly || !body.get("word").isTextual()))
                || (body.has("enabled") && !body.get("enabled").isBoolean())) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "词条须为字符串，enabled 须为布尔值");
        }
    }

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
    ApiResponse<SensitiveWordView> create(@RequestBody JsonNode body) {
        validate(body, false);
        return ApiResponse.ok(service.create(body.path("word").asText(""), body.path("enabled").asBoolean(true)));
    }

    @PatchMapping("/{id}")
    ApiResponse<SensitiveWordView> update(@PathVariable long id, @RequestBody JsonNode body) {
        validate(body, false);
        Boolean enabled = body.has("enabled") ? body.get("enabled").booleanValue() : null;
        return ApiResponse.ok(service.update(id, body.path("word").asText(null), enabled));
    }

    @PatchMapping("/{id}/status")
    ApiResponse<SensitiveWordView> status(@PathVariable long id, @RequestBody JsonNode body) {
        validate(body, true);
        return ApiResponse.ok(service.setEnabled(id, body.get("enabled").booleanValue()));
    }

    @DeleteMapping("/{id}")
    ApiResponse<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ApiResponse.ok(null);
    }
}
