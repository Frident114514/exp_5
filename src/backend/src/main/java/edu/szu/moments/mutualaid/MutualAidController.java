package edu.szu.moments.mutualaid;

import java.util.List;

import edu.szu.moments.api.ApiResponse;
import edu.szu.moments.mutualaid.MutualAidModels.*;
import org.springframework.web.bind.annotation.*;

/** 供 M05 列表与详情使用的聚合状态查询，以及失物招领状态操作。 */
@RestController
@RequestMapping("/api/v1/mutual-aid")
public class MutualAidController {
    private final MutualAidQueryService service;

    public MutualAidController(MutualAidQueryService service) {
        this.service = service;
    }

    @GetMapping("/posts/{postId}")
    public ApiResponse<MutualAidPostView> detail(@PathVariable long postId) {
        return ApiResponse.ok(service.view(postId));
    }

    @PostMapping("/posts/statuses")
    public ApiResponse<List<MutualAidPostView>> statuses(@RequestBody BatchStatusRequest request) {
        return ApiResponse.ok(service.batch(request == null ? null : request.postIds()));
    }

    @PatchMapping("/posts/{postId}/status")
    public ApiResponse<MutualAidPostView> setStatus(@PathVariable long postId,
                                                    @RequestBody LostFoundStatusRequest request) {
        return ApiResponse.ok(service.setLostFoundStatus(postId, request == null ? null : request.action()));
    }
}
