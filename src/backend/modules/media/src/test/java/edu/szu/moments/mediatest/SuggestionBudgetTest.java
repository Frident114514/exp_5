package edu.szu.moments.mediatest;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import edu.szu.moments.media.MediaModels.MediaAnalysisCandidate;
import edu.szu.moments.media.MediaProperties;
import edu.szu.moments.media.MediaService;
import edu.szu.moments.media.MediaStorage;
import edu.szu.moments.media.search.CampusEntityCatalogPort;
import edu.szu.moments.media.search.HotSearchStore;
import edu.szu.moments.media.search.LlmGatewayClient;
import edu.szu.moments.media.search.LlmGatewayClient.LlmOutcome;
import edu.szu.moments.media.search.LlmGatewayClient.PostSuggestionPayload;
import edu.szu.moments.media.search.RuleBasedQueryParser;
import edu.szu.moments.media.search.SearchModels.PostSuggestionRequest;
import edu.szu.moments.media.search.SearchModels.PostSuggestionResponse;
import edu.szu.moments.media.search.SearchModels.PostWritingStyle;
import edu.szu.moments.media.search.SearchProperties;
import edu.szu.moments.media.search.SiteSearchService;
import edu.szu.moments.media.search.SuggestionMediaProperties;
import edu.szu.moments.media.search.SuggestionMediaResolver;
import edu.szu.moments.posts.IdentityPort;
import edu.szu.moments.posts.PostModels.Actor;
import edu.szu.moments.posts.PostModels.Role;
import edu.szu.moments.posts.PostService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 验证发布建议的请求级总预算：素材处理耗时必须从同一个 deadline 扣除。 */
class SuggestionBudgetTest {

    private static final long MEDIA_ID = 10L;

    @Test
    void suggestionCanWaitBeyondSearchBudgetWithoutChangingSearchTimeout() {
        List<Duration> captured = new CopyOnWriteArrayList<>();
        service(0, 30000, captured).suggestPostDraft(request());
        assertThat(captured).hasSize(1);
        assertThat(captured.getFirst().toMillis()).isGreaterThan(15000).isLessThanOrEqualTo(30000);
        assertThat(new SearchProperties().getLlmTimeoutMs()).isEqualTo(15000);
        assertThat(new SuggestionMediaProperties().getTotalTimeoutMs()).isEqualTo(30000);
    }

    @Test
    void mediaProcessingTimeIsDeductedFromModelTimeoutBudget() {
        List<Duration> captured = new CopyOnWriteArrayList<>();
        SiteSearchService service = service(300, 1500, captured);

        PostSuggestionResponse response = service.suggestPostDraft(request());

        assertThat(captured).hasSize(1);
        assertThat(captured.getFirst().toMillis()).isGreaterThan(0).isLessThanOrEqualTo(1200);
        assertThat(response.engineMode()).isEqualTo("LLM");
    }

    @Test
    void exhaustedMediaBudgetSkipsModelCallAndReturnsBoundedFallback() {
        List<Duration> captured = new CopyOnWriteArrayList<>();
        SiteSearchService service = service(500, 350, captured);
        long start = System.nanoTime();

        PostSuggestionResponse response = service.suggestPostDraft(request());

        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        assertThat(elapsedMs).isLessThan(1500);
        assertThat(captured).isEmpty(); // 预算已耗尽，不再发起注定超时的模型调用
        assertThat(response.engineMode()).isEqualTo("FALLBACK_KEYWORD");
        assertThat(response.fallbackReason()).contains("素材处理耗时过长");
    }

    private static PostSuggestionRequest request() {
        return new PostSuggestionRequest("今天天气不错", List.of(), null, null, List.of(MEDIA_ID));
    }

    /** 用可控的慢素材处理替换文件读取，避免测试依赖真实 ffmpeg 或网络。 */
    private static SiteSearchService service(long mediaSleepMs, long totalTimeoutMs, List<Duration> captured) {
        IdentityPort identity = mock(IdentityPort.class);
        when(identity.requireActor()).thenReturn(new Actor(1L, Role.USER));

        SearchProperties searchProperties = new SearchProperties();
        searchProperties.setLlmTimeoutMs(10000);
        SuggestionMediaProperties mediaProperties = new SuggestionMediaProperties();
        mediaProperties.setTotalTimeoutMs(totalTimeoutMs);

        SuggestionMediaResolver slowResolver = new SuggestionMediaResolver(
            mock(MediaService.class), mock(MediaStorage.class), new MediaProperties(), mediaProperties) {
            @Override
            public ResolvedMedia resolve(long actorId, List<Long> mediaIds, long deadlineNanos) {
                try {
                    Thread.sleep(mediaSleepMs);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return new ResolvedMedia(List.of(), 0, 0);
            }
        };

        LlmGatewayClient llm = mock(LlmGatewayClient.class);
        when(llm.suggestPostDraftAndTags(any(), any(), anyInt(), any(), any(), any(Duration.class)))
            .thenAnswer(invocation -> {
                captured.add(invocation.getArgument(5));
                return LlmOutcome.success(new PostSuggestionPayload("文字建议", List.of(), "ok"));
            });

        return new SiteSearchService(
            mock(PostService.class), mock(MediaService.class), identity,
            mock(CampusEntityCatalogPort.class), llm, mock(RuleBasedQueryParser.class),
            mock(HotSearchStore.class), searchProperties, slowResolver, mediaProperties);
    }
}
