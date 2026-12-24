package edu.szu.moments.media;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import edu.szu.moments.media.MediaModels.*;
import edu.szu.moments.posts.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1")
public class MediaController {
    private static final MediaType HLS_PLAYLIST_TYPE = MediaType.parseMediaType("application/vnd.apple.mpegurl");
    private static final MediaType HLS_SEGMENT_TYPE = MediaType.parseMediaType("video/mp2t");

    private final MediaService service;
    private final MultipartUploadService multipartUploadService;
    private final MediaStorage storage;

    public MediaController(MediaService service, MultipartUploadService multipartUploadService, MediaStorage storage) {
        this.service = service;
        this.multipartUploadService = multipartUploadService;
        this.storage = storage;
    }

    @PostMapping(value = "/media", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<UploadedMedia> upload(@RequestParam(value = "file", required = false) MultipartFile file) {
        return ApiResponse.ok(service.upload(file));
    }

    @PostMapping(value = "/media/multipart/init", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<MultipartInitResponse> initMultipart(@RequestBody MultipartInitRequest request) {
        return ApiResponse.ok(multipartUploadService.init(request));
    }

    @PutMapping("/media/multipart/{uploadId}/parts/{partNumber}")
    public ApiResponse<MultipartPartResponse> uploadMultipartRaw(
            @PathVariable String uploadId,
            @PathVariable int partNumber,
            HttpServletRequest request) {
        try (InputStream body = request.getInputStream()) {
            return ApiResponse.ok(
                multipartUploadService.uploadPart(uploadId, partNumber, body, request.getContentLengthLong())
            );
        } catch (IOException ex) {
            throw MediaFailure.invalidFile("读取分片请求体失败");
        }
    }

    @PostMapping(value = "/media/multipart/{uploadId}/parts/{partNumber}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<MultipartPartResponse> uploadMultipartForm(
            @PathVariable String uploadId,
            @PathVariable int partNumber,
            @RequestParam(value = "file", required = false) MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() <= 0) {
            throw MediaFailure.invalidFile("分片文件不能为空");
        }
        try (InputStream body = file.getInputStream()) {
            return ApiResponse.ok(
                multipartUploadService.uploadPart(uploadId, partNumber, body, file.getSize())
            );
        } catch (IOException ex) {
            throw MediaFailure.invalidFile("读取分片文件失败");
        }
    }

    @GetMapping("/media/multipart/{uploadId}")
    public ApiResponse<MultipartSessionStatus> multipartStatus(@PathVariable String uploadId) {
        return ApiResponse.ok(multipartUploadService.status(uploadId));
    }

    @PostMapping("/media/multipart/{uploadId}/complete")
    public ApiResponse<UploadedMedia> completeMultipart(@PathVariable String uploadId) {
        return ApiResponse.ok(multipartUploadService.complete(uploadId));
    }

    @DeleteMapping("/media/multipart/{uploadId}")
    public ApiResponse<MultipartAbortResponse> abortMultipart(@PathVariable String uploadId) {
        return ApiResponse.ok(multipartUploadService.abort(uploadId));
    }

    @RequestMapping(value = "/media/{mediaId}/content", method = RequestMethod.HEAD)
    public ResponseEntity<Void> contentHead(
            @PathVariable long mediaId,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String range,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        MediaContentDescriptor desc = service.inspectPublishedContent(mediaId, range);
        HttpHeaders headers = contentHeaders(desc);
        if (!desc.partial() && matchesEtag(ifNoneMatch, desc.etag())) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).headers(headers).build();
        }
        HttpStatus status = desc.partial() ? HttpStatus.PARTIAL_CONTENT : HttpStatus.OK;
        return ResponseEntity.status(status).headers(headers).build();
    }

    @GetMapping("/media/{mediaId}/content")
    public ResponseEntity<Resource> content(
            @PathVariable long mediaId,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String range,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        MediaContentDescriptor desc = service.inspectPublishedContent(mediaId, range);
        HttpHeaders headers = contentHeaders(desc);
        if (!desc.partial() && matchesEtag(ifNoneMatch, desc.etag())) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).headers(headers).build();
        }
        Resource body = storage.openRangeResource(
            desc.storageKey(),
            desc.range().start(),
            desc.range().length()
        );
        HttpStatus status = desc.partial() ? HttpStatus.PARTIAL_CONTENT : HttpStatus.OK;
        return ResponseEntity.status(status).headers(headers).body(body);
    }

    @GetMapping({"/media/{mediaId}/thumbnail", "/media/{mediaId}/cover"})
    public ResponseEntity<byte[]> thumbnail(@PathVariable long mediaId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        ThumbnailResult thumb = service.readPublishedThumbnail(mediaId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(thumb.mimeType()));
        headers.add(HttpHeaders.CONTENT_DISPOSITION, "inline");
        // Only anonymous requests for already published thumbnails may be reused briefly.
        headers.setVary(java.util.List.of(HttpHeaders.AUTHORIZATION));
        headers.setCacheControl(authorization == null ? "private, max-age=60" : "private, no-store");
        headers.setContentLength(thumb.content().length);
        return new ResponseEntity<>(thumb.content(), headers, HttpStatus.OK);
    }

    @GetMapping("/media/summaries")
    public ApiResponse<List<MediaSummaryView>> summaries(
            @RequestParam(value = "ids", required = false) List<Long> ids) {
        return ApiResponse.ok(service.getPublishedSummaries(ids));
    }

    @GetMapping("/media/{mediaId}/meta")
    public ApiResponse<MediaMetaView> meta(@PathVariable long mediaId) {
        return ApiResponse.ok(service.getPublishedMeta(mediaId));
    }

    @GetMapping("/media/{mediaId}/hls/index.m3u8")
    public ResponseEntity<String> hlsPlaylist(@PathVariable long mediaId) {
        String playlist = service.getPublishedHlsPlaylist(mediaId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(HLS_PLAYLIST_TYPE);
        headers.setCacheControl("no-cache");
        return new ResponseEntity<>(playlist, headers, HttpStatus.OK);
    }

    @GetMapping("/media/{mediaId}/hls/{segment}")
    public ResponseEntity<byte[]> hlsSegment(
            @PathVariable long mediaId,
            @PathVariable String segment) {
        byte[] bytes = service.readPublishedHlsSegment(mediaId, segment);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(HLS_SEGMENT_TYPE);
        headers.setContentLength(bytes.length);
        return new ResponseEntity<>(bytes, headers, HttpStatus.OK);
    }

    @GetMapping("/admin/media/stats")
    public ApiResponse<MediaStorageStats> adminStats() {
        return ApiResponse.ok(service.storageStats());
    }

    @PostMapping("/admin/media/cleanup")
    public ApiResponse<CleanupSummary> adminCleanup() {
        return ApiResponse.ok(service.adminCleanupExpired());
    }

    private HttpHeaders contentHeaders(MediaContentDescriptor desc) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(desc.mimeType()));
        headers.add(HttpHeaders.ACCEPT_RANGES, "bytes");
        headers.add(HttpHeaders.CONTENT_DISPOSITION, "inline");
        headers.setETag(desc.etag());
        headers.setCacheControl("private, max-age=300");
        headers.setContentLength(desc.range().length());
        if (desc.partial()) {
            headers.add(HttpHeaders.CONTENT_RANGE, desc.range().contentRangeHeader());
        }
        return headers;
    }

    private boolean matchesEtag(String ifNoneMatch, String etag) {
        if (ifNoneMatch == null || ifNoneMatch.isBlank()) {
            return false;
        }
        for (String candidate : ifNoneMatch.split(",")) {
            String trimmed = candidate.trim();
            if ("*".equals(trimmed) || trimmed.equals(etag) || trimmed.equals("W/" + etag)) {
                return true;
            }
        }
        return false;
    }
}
