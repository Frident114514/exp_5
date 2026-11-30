package edu.szu.moments.content;

import java.time.Instant;
import java.util.List;

public final class ContentModels {
    private ContentModels() {}

    public record SensitiveWordView(long id, String word, boolean enabled,
                                    Instant createdAt, Instant updatedAt) {}

    public record SensitiveWordPage(List<SensitiveWordView> items, int page,
                                    int pageSize, long total) {}

    public record GeneratedContent(List<String> tags, String summary) {}
}
