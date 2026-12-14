package edu.szu.moments.posts;

import edu.szu.moments.interaction.CampusModels.LikeResult;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/posts/{postId}/campus-entities/{entityId}")
public class CampusPostAssociationController {
    private final CampusPostIntegration campusPosts;

    public CampusPostAssociationController(CampusPostIntegration campusPosts) {
        this.campusPosts = campusPosts;
    }

    @PutMapping
    public ApiResponse<LikeResult> link(@PathVariable long postId, @PathVariable long entityId) {
        campusPosts.changeAssociation(postId, entityId, true);
        return ApiResponse.ok(new LikeResult(true));
    }

    @DeleteMapping
    public ApiResponse<LikeResult> unlink(@PathVariable long postId, @PathVariable long entityId) {
        campusPosts.changeAssociation(postId, entityId, false);
        return ApiResponse.ok(new LikeResult(false));
    }
}
