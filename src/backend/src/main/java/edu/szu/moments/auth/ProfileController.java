package edu.szu.moments.auth;

import edu.szu.moments.api.ApiResponse;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
class ProfileController {
    record Rename(String nickname) {}
    private final ProfileService service;
    ProfileController(ProfileService service){this.service=service;}
    @PatchMapping("/api/v1/users/me/profile")
    ApiResponse<UserProfile> rename(@AuthenticationPrincipal UserProfile actor,Authentication auth,@RequestBody Rename body){
        return ApiResponse.ok(service.rename(actor,((Number)auth.getDetails()).intValue(),body.nickname()));
    }
    @PostMapping(value="/api/v1/users/me/avatar",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    ApiResponse<UserProfile> avatar(@AuthenticationPrincipal UserProfile actor,Authentication auth,@RequestPart("file") MultipartFile file){
        return ApiResponse.ok(service.avatar(actor,((Number)auth.getDetails()).intValue(),file));
    }
    @GetMapping("/api/v1/users/{id}/profile")
    ApiResponse<ProfileService.PublicProfile> profile(@PathVariable long id){return ApiResponse.ok(service.publicProfile(id));}
    @GetMapping("/api/v1/avatars/{key}")
    ResponseEntity<byte[]> content(@PathVariable String key){
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options","nosniff").body(service.content(key));
    }
}
