package edu.szu.moments.mutualaid;

import java.util.List;

import edu.szu.moments.api.ApiResponse;
import edu.szu.moments.mutualaid.MutualAidModels.*;
import org.springframework.web.bind.annotation.*;

/** 求助状态读写；公开查询走 SecurityConfiguration 放行，写接口要求登录且仅作者可操作。 */
@RestController
@RequestMapping("/api/v1/help-requests")
public class HelpRequestController {
    private final HelpRequestService service;

    public HelpRequestController(HelpRequestService service) {
        this.service = service;
    }

    @GetMapping("/{postId}")
    public ApiResponse<HelpRequestView> detail(@PathVariable long postId) {
        return ApiResponse.ok(service.get(postId));
    }

    @GetMapping
    public ApiResponse<List<HelpRequestView>> batch(@RequestParam List<Long> postIds) {
        return ApiResponse.ok(service.batch(postIds));
    }

    @PatchMapping("/{postId}/status")
    public ApiResponse<HelpRequestView> resolve(@PathVariable long postId,
                                                @RequestBody HelpStatusRequest request) {
        return ApiResponse.ok(service.resolve(postId, request == null ? null : request.action()));
    }
}
