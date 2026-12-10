package edu.szu.moments.mutualaid;

import edu.szu.moments.api.ApiResponse;
import edu.szu.moments.api.PageData;
import edu.szu.moments.mutualaid.MutualAidModels.*;
import org.springframework.web.bind.annotation.*;

/** M08 只读管理接口：列表与操作记录，不提供处理/下架写操作。 */
@RestController
@RequestMapping("/api/v1/admin/mutual-aid")
public class MutualAidAdminController {
    private final MutualAidQueryService service;

    public MutualAidAdminController(MutualAidQueryService service) {
        this.service = service;
    }

    @GetMapping("/posts")
    public ApiResponse<PageData<AdminPostView>> posts(@RequestParam(required = false) String kind,
                                                      @RequestParam(required = false) String status,
                                                      @RequestParam(defaultValue = "1") int page,
                                                      @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.adminList(kind, status, page, pageSize));
    }

    @GetMapping("/logs")
    public ApiResponse<PageData<OperationLogView>> logs(@RequestParam(required = false) Long postId,
                                                        @RequestParam(defaultValue = "1") int page,
                                                        @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.logs(postId, page, pageSize));
    }
}
