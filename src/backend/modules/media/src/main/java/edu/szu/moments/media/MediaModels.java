package edu.szu.moments.media;

import java.time.Instant;
import java.util.List;

import edu.szu.moments.posts.PostModels.MediaStatus;
import edu.szu.moments.posts.PostModels.MediaType;

public final class MediaModels {
    private MediaModels() {}

    public record UploadedMedia(
        long mediaId,
        long id,
        MediaType type,
        String mimeType,
        long size,
        String url,
        MediaStatus status,
        Instant createdAt
    ) {}

    public record InspectedFile(
        MediaType type,
        String mimeType,
        String extension,
        String originalName,
        long size
    ) {}

    public record ByteRange(long start, long end, long total) {
        public long length() {
            return end - start + 1;
        }

        public String contentRangeHeader() {
            return "bytes " + start + "-" + end + "/" + total;
        }
    }

    public record MediaStream(
        String mimeType,
        long totalSize,
        ByteRange range,
        boolean partial,
        byte[] content
    ) {}

    public record MediaContentDescriptor(
        long mediaId,
        String mimeType,
        String storageKey,
        long totalSize,
        String etag,
        ByteRange range,
        boolean partial
    ) {}

    public record ThumbnailResult(
        String mimeType,
        byte[] content
    ) {}

    public record VideoProbeInfo(
        Double durationSeconds,
        Integer width,
        Integer height,
        boolean fastStart,
        String streamMode
    ) {}

    public record MediaMetaView(
        long id,
        MediaType type,
        String mimeType,
        long size,
        String sha256,
        String url,
        String thumbnailUrl,
        String hlsUrl,
        VideoProbeInfo videoInfo
    ) {}

    /** 发布建议素材校验结果：只含短事务内读到的元数据，文件处理在事务外进行。 */
    public record MediaAnalysisCandidate(
        long id,
        MediaType type,
        MediaStatus status,
        String storageKey,
        Instant createdAt
    ) {}

    public record MediaSummaryView(
        long id,
        MediaType type,
        String url,
        String coverUrl,
        Double durationSeconds,
        Integer width,
        Integer height
    ) {}

    public record MediaStorageStats(
        long totalCount,
        long pendingCount,
        long activeCount,
        long deletedCount,
        long imageBytes,
        long videoBytes,
        long expiredPendingCount,
        long usableDiskBytes,
        boolean storageWritable,
        boolean ffmpegAvailable
    ) {}

    public record CleanupSummary(int cleanedCount, List<Long> mediaIds) {}

    public record MultipartInitRequest(
        String fileName,
        String mimeType,
        long totalSize,
        int totalParts
    ) {}

    public record MultipartInitResponse(
        String uploadId,
        String fileName,
        String mimeType,
        long totalSize,
        int totalParts,
        long maxPartBytes,
        List<Integer> uploadedParts,
        Instant createdAt
    ) {}

    public record MultipartPartResponse(
        String uploadId,
        int partNumber,
        long partSize,
        String sha256,
        List<Integer> uploadedParts,
        long uploadedBytes
    ) {}

    public record MultipartSessionStatus(
        String uploadId,
        String fileName,
        String mimeType,
        long totalSize,
        int totalParts,
        List<Integer> uploadedParts,
        List<Integer> missingParts,
        long uploadedBytes,
        Instant createdAt,
        Instant updatedAt
    ) {}

    public record MultipartAbortResponse(
        String uploadId,
        boolean aborted
    ) {}

    public record PrecheckedInit(
        String fileName,
        String mimeType
    ) {}

    public record StoredPart(
        long size,
        String sha256
    ) {}
}
