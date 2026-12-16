package edu.szu.moments.auth;
import edu.szu.moments.api.ApiResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController
class FriendRecommendationController {
    private final FriendRecommendationService service;
    FriendRecommendationController(FriendRecommendationService service) {this.service=service;}
    @GetMapping("/api/v1/friends/recommendations")
    ApiResponse<FriendRecommendationService.Result> recommendations(@AuthenticationPrincipal UserProfile actor,Authentication auth) {
        return ApiResponse.ok(service.get(actor,((Number)auth.getDetails()).intValue()));
    }
    @DeleteMapping("/api/v1/friends/recommendations/{userId}")
    ApiResponse<Void> reject(@AuthenticationPrincipal UserProfile actor,Authentication auth,@PathVariable long userId) {
        service.reject(actor,((Number)auth.getDetails()).intValue(),userId);
        return ApiResponse.ok(null);
    }
}
