package edu.szu.moments.content;

import static edu.szu.moments.content.ContentModels.GeneratedContent;

import edu.szu.moments.api.ApiResponse;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/content")
public class ModelGenerationController {
    record GenerateRequest(String text) {}

    private final ModelGenerationPort generator;

    public ModelGenerationController(ModelGenerationPort generator) {
        this.generator = generator;
    }

    @PostMapping("/generate")
    ApiResponse<GeneratedContent> generate(@RequestBody GenerateRequest request) {
        return ApiResponse.ok(generator.generate(request == null ? null : request.text()));
    }
}
