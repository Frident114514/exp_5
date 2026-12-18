package edu.szu.moments.media.postcard;

import edu.szu.moments.posts.ApiResponse;
import edu.szu.moments.media.postcard.PostcardModels.LatestPostcardResponse;
import edu.szu.moments.media.postcard.PostcardModels.MarkReadResponse;
import edu.szu.moments.media.postcard.PostcardModels.PostcardListResponse;
import org.springframework.web.bind.annotation.*;

/** 记忆明信片接口（M03，第5周）。只允许本人查询，身份来自登录上下文。 */
@RestController
@RequestMapping("/api/v1/postcards")
public class PostcardController {
    private final PostcardService service;

    public PostcardController(PostcardService service) {
        this.service = service;
    }

    /** 本周首次登录提醒：有新且未读的明信片才 hasNew=true。 */
    @GetMapping("/latest")
    public ApiResponse<LatestPostcardResponse> latest() {
        return ApiResponse.ok(service.latest());
    }

    /** 历史列表：我的 → 记忆明信片入口，无内容返回空数组。 */
    @GetMapping
    public ApiResponse<PostcardListResponse> list() {
        return ApiResponse.ok(service.list());
    }

    /** 标记已读：关闭后不再自动弹窗。 */
    @PostMapping("/{id}/read")
    public ApiResponse<MarkReadResponse> markRead(@PathVariable long id) {
        service.markRead(id);
        return ApiResponse.ok(new MarkReadResponse(true));
    }
}
