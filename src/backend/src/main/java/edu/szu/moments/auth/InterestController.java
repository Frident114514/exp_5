package edu.szu.moments.auth;

import com.fasterxml.jackson.databind.JsonNode;
import edu.szu.moments.api.ApiResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.ArrayList;

@RestController
@RequestMapping("/api/v1")
class InterestController {
    private final InterestService service;
    InterestController(InterestService service) {this.service=service;}
    @GetMapping("/interests")
    ApiResponse<InterestService.Catalog> catalog(@AuthenticationPrincipal UserProfile actor) {return ApiResponse.ok(service.catalog(actor));}
    @GetMapping("/users/me/interests")
    ApiResponse<InterestService.Selection> interests(@AuthenticationPrincipal UserProfile actor) {return ApiResponse.ok(service.interests(actor));}
    @PutMapping("/users/me/interests")
    ApiResponse<InterestService.Selection> replace(@AuthenticationPrincipal UserProfile actor,Authentication auth,@RequestBody JsonNode body) {
        InterestService.ordinary(actor);
        JsonNode ids=body.path("tagIds");
        if(!ids.isArray() || ids.size()>12) throw InterestService.invalid();
        var values=new ArrayList<Long>();
        for(var id:ids) {
            if(!id.isIntegralNumber() || !id.canConvertToLong()) throw InterestService.invalid();
            values.add(id.longValue());
        }
        return ApiResponse.ok(service.replace(actor,((Number)auth.getDetails()).intValue(),values));
    }
    @GetMapping("/users/me/recommendation-settings")
    ApiResponse<InterestService.Settings> settings(@AuthenticationPrincipal UserProfile actor) {return ApiResponse.ok(service.settings(actor));}
    @PutMapping("/users/me/recommendation-settings")
    ApiResponse<InterestService.Settings> configure(@AuthenticationPrincipal UserProfile actor,Authentication auth,@RequestBody JsonNode body) {
        InterestService.ordinary(actor);
        var receive=body.path("receiveRecommendations");var allow=body.path("allowBeingRecommended");
        if(!receive.isBoolean() || !allow.isBoolean()) throw InterestService.invalid();
        return ApiResponse.ok(service.configure(actor,((Number)auth.getDetails()).intValue(),new InterestService.Settings(receive.booleanValue(),allow.booleanValue())));
    }
}
