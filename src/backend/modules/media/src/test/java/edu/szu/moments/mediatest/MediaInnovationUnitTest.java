package edu.szu.moments.mediatest;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import javax.imageio.ImageIO;

import edu.szu.moments.media.*;
import edu.szu.moments.media.MediaModels.ThumbnailResult;
import edu.szu.moments.media.MediaModels.VideoProbeInfo;
import edu.szu.moments.media.Mp4BoxParser.ParsedMp4;
import edu.szu.moments.posts.PostModels.MediaType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.*;

class MediaInnovationUnitTest {
    @TempDir
    Path tempDir;

    private static byte[] box(String type, byte[] payload) {
        ByteBuffer buf = ByteBuffer.allocate(8 + payload.length).order(ByteOrder.BIG_ENDIAN);
        buf.putInt(8 + payload.length);
        buf.put(type.getBytes(StandardCharsets.US_ASCII));
        buf.put(payload);
        return buf.array();
    }

    private static byte[] buildSyntheticMp4(boolean moovBeforeMdat, int timescale, int durationUnits, int width, int height) {
        byte[] ftyp = box("ftyp", "isom\0\0\2\0isomiso2".getBytes(StandardCharsets.US_ASCII));

        ByteBuffer mvhd = ByteBuffer.allocate(100).order(ByteOrder.BIG_ENDIAN);
        mvhd.putInt(0); // version 0 + flags
        mvhd.putInt(0);
        mvhd.putInt(0);
        mvhd.putInt(timescale);
        mvhd.putInt(durationUnits);
        byte[] mvhdBox = box("mvhd", mvhd.array());

        ByteBuffer tkhd = ByteBuffer.allocate(84).order(ByteOrder.BIG_ENDIAN);
        tkhd.putInt(0);
        tkhd.putInt(76, width << 16);
        tkhd.putInt(80, height << 16);
        byte[] tkhdBox = box("tkhd", tkhd.array());
        byte[] trakBox = box("trak", tkhdBox);

        byte[] moovPayload = new byte[mvhdBox.length + trakBox.length];
        System.arraycopy(mvhdBox, 0, moovPayload, 0, mvhdBox.length);
        System.arraycopy(trakBox, 0, moovPayload, mvhdBox.length, trakBox.length);
        byte[] moov = box("moov", moovPayload);

        byte[] mdat = box("mdat", new byte[64]);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(ftyp);
        if (moovBeforeMdat) {
            out.writeBytes(moov);
            out.writeBytes(mdat);
        } else {
            out.writeBytes(mdat);
            out.writeBytes(moov);
        }
        return out.toByteArray();
    }

    @Test
    void parsesMp4DurationResolutionAndFastStartFlag() throws Exception {
        byte[] fastStartMp4 = buildSyntheticMp4(true, 1000, 12500, 1920, 1080);
        Path fastPath = tempDir.resolve("fast.mp4");
        Files.write(fastPath, fastStartMp4);

        ParsedMp4 fast = Mp4BoxParser.parse(fastPath);
        assertThat(fast.durationSeconds()).isEqualTo(12.5);
        assertThat(fast.width()).isEqualTo(1920);
        assertThat(fast.height()).isEqualTo(1080);
        assertThat(fast.fastStart()).isTrue();

        byte[] slowStartMp4 = buildSyntheticMp4(false, 90000, 450000, 1280, 720);
        Path slowPath = tempDir.resolve("slow.mp4");
        Files.write(slowPath, slowStartMp4);

        ParsedMp4 slow = Mp4BoxParser.parse(slowPath);
        assertThat(slow.durationSeconds()).isEqualTo(5.0);
        assertThat(slow.width()).isEqualTo(1280);
        assertThat(slow.height()).isEqualTo(720);
        assertThat(slow.fastStart()).isFalse();
    }

    @Test
    void generatesScaledThumbnailForRealPngImageAndCachesIt() throws Exception {
        BufferedImage img = new BufferedImage(1200, 800, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(42, 120, 210));
        g.fillRect(0, 0, 1200, 800);
        g.setColor(Color.WHITE);
        g.fillOval(200, 150, 400, 400);
        g.dispose();

        ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
        ImageIO.write(img, "png", pngOut);
        byte[] pngBytes = pngOut.toByteArray();

        MediaProperties props = new MediaProperties();
        props.setStorageDir(tempDir.toString());
        props.setThumbnailMaxWidth(480);
        MediaStorage storage = new MediaStorage(props);
        ThumbnailService thumbService = new ThumbnailService(storage, props);

        String key = storage.store(new MockMultipartFile("file", "photo.png", "image/png", pngBytes), "png", Instant.now());
        MediaEntity entity = new MediaEntity(1L, MediaType.IMAGE, "image/png", "photo.png", pngBytes.length, key, Instant.now());
        // Simulate assigned database ID via reflection
        var idField = MediaEntity.class.getDeclaredField("id");
        idField.setAccessible(true);
        idField.set(entity, 88L);

        ThumbnailResult result = thumbService.getOrGenerate(entity);
        assertThat(result.mimeType()).isEqualTo("image/jpeg");
        BufferedImage scaled = ImageIO.read(new java.io.ByteArrayInputStream(result.content()));
        assertThat(scaled.getWidth()).isEqualTo(480);
        assertThat(scaled.getHeight()).isEqualTo(320);
        assertThat(Files.isRegularFile(storage.derivedDir("thumbs").resolve("88.jpg"))).isTrue();
    }

    @Test
    void buildsValidByteRangeHlsPlaylistAndRejectsPathTraversalSegments() throws Exception {
        byte[] mp4 = buildSyntheticMp4(true, 1000, 8000, 1280, 720);
        MediaProperties props = new MediaProperties();
        props.setStorageDir(tempDir.toString());
        props.setHlsSegmentBytes(256);
        props.setFfmpegPath("nonexistent-ffmpeg-binary-for-unit-test");

        MediaStorage storage = new MediaStorage(props);
        VideoStreamService streamService = new VideoStreamService(storage, props);
        assertThat(streamService.isFfmpegAvailable()).isFalse();

        String key = storage.store(new MockMultipartFile("file", "clip.mp4", "video/mp4", mp4), "mp4", Instant.now());
        MediaEntity entity = new MediaEntity(1L, MediaType.VIDEO, "video/mp4", "clip.mp4", mp4.length, key, Instant.now());
        var idField = MediaEntity.class.getDeclaredField("id");
        idField.setAccessible(true);
        idField.set(entity, 77L);

        VideoProbeInfo probe = streamService.probe(entity);
        assertThat(probe.durationSeconds()).isEqualTo(8.0);
        assertThat(probe.width()).isEqualTo(1280);
        assertThat(probe.height()).isEqualTo(720);
        assertThat(probe.fastStart()).isTrue();
        assertThat(probe.streamMode()).isEqualTo("JAVA_BYTERANGE_HLS");

        String m3u8 = streamService.getOrBuildPlaylist(entity);
        assertThat(m3u8)
            .contains("#EXTM3U")
            .contains("#EXT-X-VERSION:4")
            .contains("#EXT-X-BYTERANGE:")
            .contains("/api/v1/media/77/content")
            .contains("#EXT-X-ENDLIST");

        assertThatThrownBy(() -> streamService.readHlsSegment(entity, "../secret.ts"))
            .isInstanceOf(MediaFailure.class)
            .extracting("status")
            .isEqualTo(400);
    }

    @Test
    void rejectsPathTraversalMultipartUploadIdAndCleansExpiredMultipartSessions() throws Exception {
        MediaProperties props = new MediaProperties();
        props.setStorageDir(tempDir.toString());
        MediaStorage storage = new MediaStorage(props);

        assertThatThrownBy(() -> storage.resolveMultipartDir("../evil"))
            .isInstanceOf(MediaFailure.class)
            .extracting("status")
            .isEqualTo(400);

        String expiredId = "0123456789abcdef0123456789abcdef";
        String freshId = "fedcba9876543210fedcba9876543210";

        storage.writePartAtomically(expiredId, 1, new ByteArrayInputStream("part1".getBytes(StandardCharsets.UTF_8)), 1024);
        Files.writeString(
            storage.resolveMultipartDir(expiredId).resolve("session.properties"),
            "updatedAtEpochMilli=1000\n",
            StandardCharsets.UTF_8
        );

        storage.writePartAtomically(freshId, 1, new ByteArrayInputStream("part2".getBytes(StandardCharsets.UTF_8)), 1024);
        long nowMs = 1_796_000_000_000L;
        Files.writeString(
            storage.resolveMultipartDir(freshId).resolve("session.properties"),
            "updatedAtEpochMilli=" + nowMs + "\n",
            StandardCharsets.UTF_8
        );

        int cleaned = storage.cleanupExpiredMultipartSessions(Instant.ofEpochMilli(nowMs - 10_000L));
        assertThat(cleaned).isEqualTo(1);
        assertThat(Files.exists(storage.resolveMultipartDir(expiredId))).isFalse();
        assertThat(Files.exists(storage.resolveMultipartDir(freshId))).isTrue();

        byte[] mergedHeader = storage.readLeadingBytes(List.of(storage.resolveMultipartPart(freshId, 1)), 16);
        assertThat(mergedHeader).isEqualTo("part2".getBytes(StandardCharsets.UTF_8));
    }
}
