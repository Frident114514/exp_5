package edu.szu.moments.mediatest;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.imageio.ImageIO;

import edu.szu.moments.media.MediaFailure;
import edu.szu.moments.media.MediaModels.MediaAnalysisCandidate;
import edu.szu.moments.media.MediaProperties;
import edu.szu.moments.media.MediaService;
import edu.szu.moments.media.MediaStorage;
import edu.szu.moments.media.search.SuggestionMediaProperties;
import edu.szu.moments.media.search.SuggestionMediaResolver;
import edu.szu.moments.posts.PostModels.MediaStatus;
import edu.szu.moments.posts.PostModels.MediaType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 验证素材处理：不做文件处理时不自带事务，且有明确并发上限（多余请求 429 有界拒绝）。 */
class SuggestionMediaResolverTest {
    @TempDir
    Path tempDir;

    @Test
    void resolveIsNotTransactionalAndRejectsWhenProcessingConcurrencyIsFull() throws Exception {
        // 结构约束：resolve 本身不加 @Transactional，数据库校验由 MediaService 短事务完成。
        assertThat(SuggestionMediaResolver.class
            .getMethod("resolve", long.class, List.class)
            .isAnnotationPresent(Transactional.class)).isFalse();

        BufferedImage img = new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(0, 0, 32, 32);
        g.dispose();
        Path imagePath = tempDir.resolve("blue.png");
        ImageIO.write(img, "png", imagePath.toFile());

        MediaService mediaService = mock(MediaService.class);
        MediaStorage storage = mock(MediaStorage.class);
        MediaProperties mediaProperties = new MediaProperties();
        SuggestionMediaProperties properties = new SuggestionMediaProperties();
        properties.setMaxConcurrentMediaProcessing(1);
        properties.setMaxImageEdge(64);
        SuggestionMediaResolver resolver = new SuggestionMediaResolver(mediaService, storage, mediaProperties, properties);

        when(mediaService.inspectForSuggestion(eq(1L), anyList()))
            .thenReturn(List.of(new MediaAnalysisCandidate(10L, MediaType.IMAGE, MediaStatus.ACTIVE,
                "key/blue.png", Instant.now())));

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch gate = new CountDownLatch(1);
        AtomicBoolean transactionActiveDuringFileRead = new AtomicBoolean(true);
        when(storage.resolveSafePath("key/blue.png")).thenAnswer(invocation -> {
            transactionActiveDuringFileRead.set(TransactionSynchronizationManager.isActualTransactionActive());
            entered.countDown();
            assertThat(gate.await(5, TimeUnit.SECONDS)).isTrue();
            return imagePath;
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<SuggestionMediaResolver.ResolvedMedia> first =
                pool.submit(() -> resolver.resolve(1L, List.of(10L)));
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();

            // 第二个请求在并发已满时立即 429 有界拒绝，不排队等待
            assertThatThrownBy(() -> resolver.resolve(1L, List.of(10L)))
                .isInstanceOfSatisfying(MediaFailure.class, failure -> {
                    assertThat(failure.status()).isEqualTo(429);
                    assertThat(failure.code()).isEqualTo("RATE_LIMITED");
                });

            gate.countDown();
            SuggestionMediaResolver.ResolvedMedia resolved = first.get(3, TimeUnit.SECONDS);
            assertThat(resolved.dataUrls()).hasSize(1);
            assertThat(resolved.dataUrls().getFirst()).startsWith("data:image/jpeg;base64,");
            // 文件读取阶段没有活动数据库事务
            assertThat(transactionActiveDuringFileRead).isFalse();
        } finally {
            gate.countDown();
            pool.shutdownNow();
        }
    }
}
