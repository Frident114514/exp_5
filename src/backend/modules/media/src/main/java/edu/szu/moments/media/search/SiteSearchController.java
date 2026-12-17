package edu.szu.moments.media.search;

import java.util.List;

import edu.szu.moments.media.search.SearchModels.*;
import edu.szu.moments.posts.ApiResponse;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class SiteSearchController {
    private final SiteSearchService searchService;

    public SiteSearchController(SiteSearchService searchService) {
        this.searchService = searchService;
    }

    @PostMapping("/search/natural")
    public ApiResponse<NaturalSearchResponse> naturalSearchPost(@RequestBody(required = false) NaturalSearchRequest request) {
        return ApiResponse.ok(searchService.naturalSearch(request));
    }

    @GetMapping("/search/natural")
    public ApiResponse<NaturalSearchResponse> naturalSearchGet(
            @RequestParam("q") String query,
            @RequestParam(value = "targetTypes", required = false) List<TargetType> targetTypes,
            @RequestParam(value = "contentType", required = false) ContentFilterType contentType,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "pageSize", required = false) Integer pageSize,
            @RequestParam(value = "mode", required = false) SearchMode mode) {
        return ApiResponse.ok(searchService.naturalSearch(
            new NaturalSearchRequest(query, targetTypes, contentType, page, pageSize, mode)
        ));
    }

    @GetMapping("/search/hot")
    public ApiResponse<HotSearchResponse> hotSearches() {
        return ApiResponse.ok(searchService.hotSearches());
    }

    @PostMapping("/search/entity-suggestions")
    public ApiResponse<EntitySuggestionResponse> suggestEntities(
            @RequestBody(required = false) EntitySuggestionRequest request) {
        return ApiResponse.ok(searchService.suggestEntities(request));
    }

    @PostMapping("/search/post-suggestions")
    public ApiResponse<PostSuggestionResponse> suggestPostDraft(
            @RequestBody(required = false) PostSuggestionRequest request) {
        return ApiResponse.ok(searchService.suggestPostDraft(request));
    }

    @GetMapping("/admin/search/hot/blocked")
    public ApiResponse<BlockedHotTermsResponse> listBlockedHotTerms() {
        return ApiResponse.ok(searchService.listBlockedHotTerms());
    }

    @PostMapping("/admin/search/hot/block")
    public ApiResponse<BlockHotTermResponse> blockHotTerm(
            @RequestBody(required = false) BlockHotTermRequest request) {
        return ApiResponse.ok(searchService.setHotTermBlocked(request));
    }
}
