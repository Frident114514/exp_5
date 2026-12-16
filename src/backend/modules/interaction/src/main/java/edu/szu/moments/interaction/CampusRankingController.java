package edu.szu.moments.interaction;

import static edu.szu.moments.interaction.CampusModels.*;
import static edu.szu.moments.posts.PostModels.PageView;

import java.time.LocalDate;
import java.time.YearMonth;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import edu.szu.moments.posts.ApiResponse;

@RestController
@RequestMapping("/api/v1")
public class CampusRankingController {
    private final CampusRankingService service;

    public CampusRankingController(CampusRankingService service) {
        this.service = service;
    }

    @PutMapping("/posts/{postId}/like")
    public ApiResponse<LikeResult> likePost(@PathVariable long postId) {
        return ApiResponse.ok(service.likePost(postId, true));
    }

    @DeleteMapping("/posts/{postId}/like")
    public ApiResponse<LikeResult> unlikePost(@PathVariable long postId) {
        return ApiResponse.ok(service.likePost(postId, false));
    }

    @GetMapping("/rankings/posts/weekly")
    public ApiResponse<WeeklyRanking> currentWeekly() {
        return ApiResponse.ok(service.currentWeeklyRanking());
    }

    @GetMapping("/rankings/posts/weekly/{weekStart}")
    public ApiResponse<WeeklyRanking> weekly(@PathVariable LocalDate weekStart) {
        return ApiResponse.ok(service.weeklyRanking(weekStart));
    }

    @PostMapping("/campus-entities")
    public ApiResponse<EntityState> submit(@RequestBody JsonNode body) {
        return ApiResponse.ok(service.submit(CampusInput.submission(body)));
    }

    @PutMapping("/campus-entities/{id}")
    public ApiResponse<EntityState> revise(@PathVariable long id, @RequestBody JsonNode body) {
        return ApiResponse.ok(service.revise(id, CampusInput.submission(body)));
    }

    @GetMapping("/campus-entities")
    public ApiResponse<PageView<Entry>> entities(@RequestParam Type type,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.listEntities(type, page, pageSize));
    }

    @GetMapping("/campus-entities/{id}")
    public ApiResponse<Entry> entity(@PathVariable long id,
            @RequestParam(required = false) YearMonth month) {
        return ApiResponse.ok(service.getEntity(id, month));
    }

    @GetMapping("/admin/campus-entities")
    public ApiResponse<PageView<AdminEntry>> reviewQueue(
            @RequestParam(required = false) Status status,
            @RequestParam(required = false) Type type,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.listForReview(status, type, page, pageSize));
    }

    @PostMapping("/admin/campus-entities/{id}/review")
    public ApiResponse<EntityState> review(@PathVariable long id, @RequestBody JsonNode body) {
        return ApiResponse.ok(service.review(id, CampusInput.review(body)));
    }

    @PutMapping("/campus-entities/{id}/like")
    public ApiResponse<LikeResult> likeEntity(@PathVariable long id) {
        return ApiResponse.ok(service.likeEntity(id, true));
    }

    @DeleteMapping("/campus-entities/{id}/like")
    public ApiResponse<LikeResult> unlikeEntity(@PathVariable long id) {
        return ApiResponse.ok(service.likeEntity(id, false));
    }

    @PutMapping("/campus-entities/{id}/rating")
    public ApiResponse<EntityRatingResult> rateEntity(@PathVariable long id, @RequestBody JsonNode body) {
        return ApiResponse.ok(service.rateEntity(id, CampusInput.score(body)));
    }

    @PostMapping("/campus-entities/{id}/comments")
    public ApiResponse<CampusComment> addComment(@PathVariable long id, @RequestBody JsonNode body) {
        return ApiResponse.ok(service.addEntityComment(id, CampusInput.comment(body)));
    }

    @GetMapping("/campus-entities/{id}/comments")
    public ApiResponse<PageView<CampusComment>> comments(@PathVariable long id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.listEntityComments(id, page, pageSize));
    }

    @DeleteMapping("/campus-entities/{id}/comments/{commentId}")
    public ApiResponse<DeleteResult> deleteComment(@PathVariable long id, @PathVariable long commentId) {
        return ApiResponse.ok(service.deleteEntityComment(id, commentId));
    }

    @GetMapping("/rankings/campus")
    public ApiResponse<PageView<CampusRank>> ranking(@RequestParam Type type,
            @RequestParam(defaultValue = "RED") Direction direction,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.liveRanking(type, direction, page, pageSize));
    }

    @GetMapping("/rankings/campus/history")
    public ApiResponse<PageView<CampusRank>> history(@RequestParam Type type,
            @RequestParam YearMonth month,
            @RequestParam(defaultValue = "RED") Direction direction,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.ok(service.monthHistory(type, month, direction, page, pageSize));
    }
}
