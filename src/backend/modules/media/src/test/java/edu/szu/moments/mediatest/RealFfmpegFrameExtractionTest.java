package edu.szu.moments.mediatest;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import edu.szu.moments.media.MediaModels.MediaAnalysisCandidate;
import edu.szu.moments.media.MediaProperties;
import edu.szu.moments.media.MediaService;
import edu.szu.moments.media.MediaStorage;
import edu.szu.moments.media.search.SuggestionMediaProperties;
import edu.szu.moments.media.search.SuggestionMediaResolver;
import edu.szu.moments.posts.PostModels.MediaStatus;
import edu.szu.moments.posts.PostModels.MediaType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 真实 FFmpeg 抽帧实测（M03，第5周复核补测）：
 * 用真实 ffmpeg 生成一段随时间变化的 MP4，走 SuggestionMediaResolver 的抽帧分支，
 * 验证产出的是可解码、非空的 JPEG data URL；同时验证抽帧失败会被计为 failed，
 * 而不是让素材无声消失、把纯文字建议说成已分析画面。
 *
 * 只有显式指定 MOMENTS_TEST_FFMPEG=<真实 ffmpeg 可执行文件> 时运行，避免把个人机器路径写进仓库。
 */
@EnabledIfEnvironmentVariable(named = "MOMENTS_TEST_FFMPEG", matches = ".+")
class RealFfmpegFrameExtractionTest {
    @TempDir
    Path tempDir;

    @Test
    void extractsDecodableFramesFromRealMp4() throws Exception {
        String ffmpeg = System.getenv("MOMENTS_TEST_FFMPEG");
        Path video = tempDir.resolve("clip.mp4");
        generateVideo(ffmpeg, video);

        SuggestionMediaResolver resolver = resolverFor(ffmpeg, video);
        SuggestionMediaResolver.ResolvedMedia resolved = resolver.resolve(1L, List.of(10L));

        assertThat(resolved.skipped()).isZero();
        assertThat(resolved.failed()).isZero();
        assertThat(resolved.dataUrls()).hasSize(2);
        byte[] first = null;
        for (String url : resolved.dataUrls()) {
            assertThat(url).startsWith("data:image/jpeg;base64,");
            byte[] jpeg = Base64.getDecoder().decode(url.substring(url.indexOf(',') + 1));
            assertThat(jpeg.length).isGreaterThan(0);
            BufferedImage frame = ImageIO.read(new ByteArrayInputStream(jpeg));
            assertThat(frame).isNotNull();
            assertThat(frame.getWidth()).isEqualTo(512); // scale='512:-1' 生效
            if (first == null) {
                first = jpeg;
            } else {
                assertThat(jpeg).isNotEqualTo(first); // -ss 0s / 2s 抽到不同画面
            }
        }
    }

    @Test
    void videoWithNoExtractedFrameIsCountedAsFailedNotSilentlyDropped() throws Exception {
        Path video = tempDir.resolve("not-a-video.mp4");
        Files.write(video, new byte[]{1, 2, 3, 4});
        SuggestionMediaResolver resolver = resolverFor(System.getenv("MOMENTS_TEST_FFMPEG"), video);

        SuggestionMediaResolver.ResolvedMedia resolved = resolver.resolve(1L, List.of(10L));

        assertThat(resolved.dataUrls()).isEmpty();
        assertThat(resolved.failed()).isEqualTo(1); // 抽不到帧必须显式告知上层
    }

    @Test
    void consecutiveRealFrameTimeoutsStayWithinRequestBudget() throws Exception {
        String ffmpeg = System.getenv("MOMENTS_TEST_FFMPEG");
        Path video = tempDir.resolve("clip.mp4");
        generateVideo(ffmpeg, video);
        List<Long> ids = List.of(10L, 11L, 12L, 13L, 14L);

        MediaService mediaService = mock(MediaService.class);
        MediaStorage storage = mock(MediaStorage.class);
        MediaProperties mediaProperties = new MediaProperties();
        mediaProperties.setFfmpegPath(ffmpeg);
        SuggestionMediaProperties properties = new SuggestionMediaProperties();
        properties.setVideoFramesEnabled(true);
        properties.setVideoFrameCount(2);
        properties.setVideoFrameTimeoutMs(20); // 真实抽帧必然超时
        properties.setMaxImageEdge(512);
        when(mediaService.inspectForSuggestion(eq(1L), anyList())).thenAnswer(invocation -> ids.stream()
            .map(id -> new MediaAnalysisCandidate(id, MediaType.VIDEO, MediaStatus.ACTIVE,
                "key/clip-" + id + ".mp4", Instant.now())).toList());
        for (long id : ids) {
            when(storage.resolveSafePath("key/clip-" + id + ".mp4")).thenReturn(video);
        }
        SuggestionMediaResolver resolver =
            new SuggestionMediaResolver(mediaService, storage, mediaProperties, properties);

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(120);
        long start = System.nanoTime();
        SuggestionMediaResolver.ResolvedMedia resolved = resolver.resolve(1L, ids, deadline);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        assertThat(elapsedMs).as("连续抽帧超时不得叠加突破请求总预算").isLessThan(1500L);
        assertThat(resolved.dataUrls()).isEmpty();
        assertThat(resolved.skipped()).as("预算耗尽后剩余视频直接跳过").isGreaterThan(0);
        assertThat(resolved.skipped() + resolved.failed()).isEqualTo(ids.size());
    }

    private static void generateVideo(String ffmpeg, Path video) throws Exception {
        Process generate = new ProcessBuilder(ffmpeg, "-y", "-f", "lavfi", "-i",
            "testsrc=size=320x240:rate=10:duration=6", "-pix_fmt", "yuv420p",
            "-c:v", "libx264", "-preset", "ultrafast", video.toString())
            .redirectErrorStream(true).start();
        assertThat(generate.waitFor(30, TimeUnit.SECONDS)).isTrue();
        org.junit.jupiter.api.Assumptions.assumeTrue(generate.exitValue() == 0 && Files.size(video) > 0,
            "本机 ffmpeg 无法生成测试视频");
    }

    private SuggestionMediaResolver resolverFor(String ffmpeg, Path video) {
        MediaService mediaService = mock(MediaService.class);
        MediaStorage storage = mock(MediaStorage.class);
        MediaProperties mediaProperties = new MediaProperties();
        mediaProperties.setFfmpegPath(ffmpeg);
        SuggestionMediaProperties properties = new SuggestionMediaProperties();
        properties.setVideoFramesEnabled(true);
        properties.setVideoFrameCount(2);
        properties.setVideoFrameIntervalSeconds(2);
        properties.setVideoFrameTimeoutMs(5000);
        properties.setMaxImageEdge(512);
        when(mediaService.inspectForSuggestion(eq(1L), anyList())).thenReturn(List.of(
            new MediaAnalysisCandidate(10L, MediaType.VIDEO, MediaStatus.ACTIVE, "key/clip.mp4", Instant.now())
        ));
        when(storage.resolveSafePath("key/clip.mp4")).thenReturn(video);
        return new SuggestionMediaResolver(mediaService, storage, mediaProperties, properties);
    }
}
