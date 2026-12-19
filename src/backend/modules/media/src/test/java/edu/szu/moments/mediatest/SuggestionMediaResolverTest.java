package edu.szu.moments.mediatest;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;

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
    void transparentPngIsFlattenedOntoWhiteRgbAndEncodedAsNonEmptyJpeg() throws Exception {
        // 小图（不缩放，最容易直接把 ARGB 交给 JPEG 编码器）与大图（走缩放）都使用透明 PNG
        Path small = writeTransparentPng(tempDir.resolve("transparent-small.png"), 48, 32);
        Path large = writeTransparentPng(tempDir.resolve("transparent-large.png"), 200, 100);

        MediaService mediaService = mock(MediaService.class);
        MediaStorage storage = mock(MediaStorage.class);
        MediaProperties mediaProperties = new MediaProperties();
        SuggestionMediaProperties properties = new SuggestionMediaProperties();
        properties.setMaxImageEdge(64);
        SuggestionMediaResolver resolver = new SuggestionMediaResolver(mediaService, storage, mediaProperties, properties);

        when(mediaService.inspectForSuggestion(eq(1L), anyList())).thenReturn(List.of(
            new MediaAnalysisCandidate(10L, MediaType.IMAGE, MediaStatus.ACTIVE, "key/small.png", Instant.now()),
            new MediaAnalysisCandidate(11L, MediaType.IMAGE, MediaStatus.ACTIVE, "key/large.png", Instant.now())
        ));
        when(storage.resolveSafePath("key/small.png")).thenReturn(small);
        when(storage.resolveSafePath("key/large.png")).thenReturn(large);

        SuggestionMediaResolver.ResolvedMedia resolved = resolver.resolve(1L, List.of(10L, 11L));
        assertThat(resolved.skipped()).isZero();
        assertThat(resolved.dataUrls()).hasSize(2);

        for (int i = 0; i < 2; i++) {
            String url = resolved.dataUrls().get(i);
            assertThat(url).startsWith("data:image/jpeg;base64,");
            byte[] jpeg = Base64.getDecoder().decode(url.substring(url.indexOf(',') + 1));
            assertThat(jpeg.length).isGreaterThan(0);
            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(jpeg));
            assertThat(decoded).isNotNull();
            if (i == 0) {
                // 小图保持原尺寸；透明像素应合成到白底而不是透明/黑色
                assertThat(decoded.getWidth()).isEqualTo(48);
                assertThat(decoded.getHeight()).isEqualTo(32);
                int corner = decoded.getRGB(0, 0);
                assertThat((corner >> 16) & 0xff).isGreaterThan(230);
                assertThat((corner >> 8) & 0xff).isGreaterThan(230);
                assertThat(corner & 0xff).isGreaterThan(230);
                // 不透明红色区域仍保留
                int center = decoded.getRGB(24, 16);
                assertThat((center >> 16) & 0xff).isGreaterThan(180);
                assertThat((center >> 8) & 0xff).isLessThan(90);
            } else {
                // 大图按最长边 64 缩放
                assertThat(decoded.getWidth()).isEqualTo(64);
                assertThat(decoded.getHeight()).isEqualTo(32);
                int corner = decoded.getRGB(0, 0);
                assertThat((corner >> 16) & 0xff).isGreaterThan(230);
                assertThat((corner >> 8) & 0xff).isGreaterThan(230);
                assertThat(corner & 0xff).isGreaterThan(230);
            }
        }
    }

    @Test
    void imageBudgetIsCountedPerMediaAndDecodedPixelBudgetIsEnforced() throws Exception {
        Path a = writeTransparentPng(tempDir.resolve("a.png"), 48, 32);
        Path b = writeTransparentPng(tempDir.resolve("b.png"), 48, 32);
        Path c = writeTransparentPng(tempDir.resolve("c.png"), 48, 32);

        MediaService mediaService = mock(MediaService.class);
        MediaStorage storage = mock(MediaStorage.class);
        MediaProperties mediaProperties = new MediaProperties();
        SuggestionMediaProperties properties = new SuggestionMediaProperties();
        properties.setMaxImageCount(1);
        properties.setMaxImageEdge(64);
        SuggestionMediaResolver resolver = new SuggestionMediaResolver(mediaService, storage, mediaProperties, properties);

        when(mediaService.inspectForSuggestion(eq(1L), anyList())).thenReturn(List.of(
            new MediaAnalysisCandidate(10L, MediaType.IMAGE, MediaStatus.ACTIVE, "key/a.png", Instant.now()),
            new MediaAnalysisCandidate(11L, MediaType.IMAGE, MediaStatus.ACTIVE, "key/b.png", Instant.now()),
            new MediaAnalysisCandidate(12L, MediaType.IMAGE, MediaStatus.ACTIVE, "key/c.png", Instant.now())
        ));
        when(storage.resolveSafePath("key/a.png")).thenReturn(a);
        when(storage.resolveSafePath("key/b.png")).thenReturn(b);
        when(storage.resolveSafePath("key/c.png")).thenReturn(c);

        List<Long> ids = List.of(10L, 11L, 12L);
        SuggestionMediaResolver.ResolvedMedia limited = resolver.resolve(1L, ids);
        assertThat(limited.dataUrls()).hasSize(1);
        assertThat(limited.skipped()).isEqualTo(2); // 跳过数按素材计，不按帧/图计
        assertThat(limited.failed()).isZero();

        // 解码后像素超预算的图安全跳过：不 OOM、不把空 data URL 交给模型
        properties.setMaxImageCount(4);
        properties.setMaxDecodedPixels(1000); // 48*32=1536 像素，超预算
        SuggestionMediaResolver.ResolvedMedia overBudget = resolver.resolve(1L, ids);
        assertThat(overBudget.dataUrls()).isEmpty();
        assertThat(overBudget.failed()).isEqualTo(3); // 解析失败单独计数，供上层明确提示
        assertThat(overBudget.skipped()).isZero();
    }

    @Test
    void smallFileWithHugeDimensionsIsRejectedBeforeDecodingPixels() throws Exception {
        // 8000x8000 全白 PNG：deflate 后仅几十 KB，但完整解码需约 256MB 内存。
        Path huge = writeHugeWhitePng(tempDir.resolve("huge.png"), 8000, 8000);
        assertThat(Files.size(huge)).as("约 200KB 的文件，解码后却需约 256MB 内存").isLessThan(500_000L);

        MediaService mediaService = mock(MediaService.class);
        MediaStorage storage = mock(MediaStorage.class);
        SuggestionMediaProperties properties = new SuggestionMediaProperties();
        properties.setMaxDecodedPixels(20_000_000L);
        SuggestionMediaResolver resolver = new SuggestionMediaResolver(
            mediaService, storage, new MediaProperties(), properties);
        when(mediaService.inspectForSuggestion(eq(1L), anyList())).thenReturn(List.of(
            new MediaAnalysisCandidate(10L, MediaType.IMAGE, MediaStatus.ACTIVE, "key/huge.png", Instant.now())
        ));
        when(storage.resolveSafePath("key/huge.png")).thenReturn(huge);

        long start = System.nanoTime();
        SuggestionMediaResolver.ResolvedMedia resolved = resolver.resolve(1L, List.of(10L));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        assertThat(resolved.dataUrls()).isEmpty();
        assertThat(resolved.failed()).isEqualTo(1);
        assertThat(resolved.skipped()).isZero();
        assertThat(elapsedMs).as("宽高校验必须在解码前完成，不应出现大内存解码耗时").isLessThan(3000L);
    }

    @Test
    void requestBudgetBoundsConsecutiveSlowFrameExtractions() {
        attempts.set(0);
        List<Long> ids = LongStream.rangeClosed(1, 9).boxed().toList();
        MediaService mediaService = mock(MediaService.class);
        MediaStorage storage = mock(MediaStorage.class);
        SuggestionMediaProperties properties = new SuggestionMediaProperties();
        properties.setMaxMediaCount(9);
        SuggestionMediaResolver resolver = new SuggestionMediaResolver(
            mediaService, storage, new MediaProperties(), properties) {
            @Override
            protected List<String> videoKeyframeDataUrls(MediaAnalysisCandidate c, long deadlineNanos) {
                attempts.incrementAndGet();
                try {
                    Thread.sleep(150); // 模拟一次慢/超时的抽帧
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return List.of();
            }
        };
        when(mediaService.inspectForSuggestion(eq(1L), anyList())).thenAnswer(invocation ->
            ids.stream().map(id -> new MediaAnalysisCandidate(id, MediaType.VIDEO, MediaStatus.ACTIVE,
                "key/clip-" + id + ".mp4", Instant.now())).toList());

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(400);
        long start = System.nanoTime();
        SuggestionMediaResolver.ResolvedMedia resolved = resolver.resolve(1L, ids, deadline);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        assertThat(elapsedMs).as("连续抽帧失败不得叠加突破请求总预算").isLessThan(1500L);
        assertThat(attempts.get()).isLessThanOrEqualTo(3);
        assertThat(resolved.dataUrls()).isEmpty();
        assertThat(resolved.skipped() + resolved.failed()).isEqualTo(ids.size());
        assertThat(resolved.skipped()).isGreaterThan(0); // 预算耗尽后剩余素材直接跳过
    }

    @Test
    void missingFfmpegBinaryCountsAsFailedAndReleasesTemporaryFrames() throws Exception {
        Path video = tempDir.resolve("clip.mp4");
        Files.write(video, new byte[]{1, 2, 3, 4});
        MediaService mediaService = mock(MediaService.class);
        MediaStorage storage = mock(MediaStorage.class);
        MediaProperties mediaProperties = new MediaProperties();
        mediaProperties.setFfmpegPath(tempDir.resolve("not-installed-ffmpeg.exe").toString());
        SuggestionMediaProperties properties = new SuggestionMediaProperties();
        properties.setVideoFramesEnabled(true);
        properties.setVideoFrameCount(2);
        properties.setVideoFrameTimeoutMs(1000);
        when(mediaService.inspectForSuggestion(eq(1L), anyList())).thenReturn(List.of(
            new MediaAnalysisCandidate(10L, MediaType.VIDEO, MediaStatus.ACTIVE, "key/clip.mp4", Instant.now())));
        when(storage.resolveSafePath("key/clip.mp4")).thenReturn(video);
        SuggestionMediaResolver resolver =
            new SuggestionMediaResolver(mediaService, storage, mediaProperties, properties);

        long framesBefore = countFrameTempDirs();
        SuggestionMediaResolver.ResolvedMedia resolved = resolver.resolve(1L, List.of(10L),
            System.nanoTime() + TimeUnit.SECONDS.toNanos(5));

        assertThat(resolved.dataUrls()).isEmpty();
        assertThat(resolved.failed()).as("FFmpeg 不可用必须计入解析失败，不能让素材无声消失").isEqualTo(1);
        assertThat(resolved.skipped()).isZero();
        assertThat(countFrameTempDirs()).as("抽帧临时目录必须在 finally 中释放").isEqualTo(framesBefore);
    }

    private static long countFrameTempDirs() throws Exception {
        Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
        try (var stream = Files.list(tmp)) {
            return stream.filter(p -> p.getFileName().toString().startsWith("m03-frames-")).count();
        }
    }

    /** 手工构造大尺寸纯色 PNG：只写 IHDR + 高压缩比 IDAT，文件很小但像素巨大。 */
    private static Path writeHugeWhitePng(Path target, int width, int height) throws Exception {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(compressed)) {
            byte[] row = new byte[1 + width * 3];
            Arrays.fill(row, (byte) 0xff);
            row[0] = 0; // filter: none
            for (int y = 0; y < height; y++) {
                deflater.write(row);
            }
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        png.write(new byte[]{(byte) 137, 80, 78, 71, 13, 10, 26, 10});
        ByteBuffer ihdr = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN);
        ihdr.putInt(width).putInt(height).put((byte) 8).put((byte) 2)
            .put((byte) 0).put((byte) 0).put((byte) 0);
        writePngChunk(png, "IHDR", ihdr.array());
        writePngChunk(png, "IDAT", compressed.toByteArray());
        writePngChunk(png, "IEND", new byte[0]);
        Files.write(target, png.toByteArray());
        return target;
    }

    private static void writePngChunk(ByteArrayOutputStream out, String type, byte[] data) throws Exception {
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        DataOutputStream dos = new DataOutputStream(out);
        dos.writeInt(data.length);
        dos.write(typeBytes);
        dos.write(data);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        dos.writeInt((int) crc.getValue());
    }

    private static final AtomicInteger attempts = new AtomicInteger();

    private static Path writeTransparentPng(Path target, int width, int height) throws Exception {
        BufferedImage rgba = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = rgba.createGraphics();
        // 默认全透明；中间画一块不透明红色，验证透明底与真实前景都被正确编码
        g.setColor(new Color(255, 0, 0, 255));
        g.fillRect(width / 4, height / 4, width / 2, height / 2);
        g.dispose();
        ImageIO.write(rgba, "png", target.toFile());
        return target;
    }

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
