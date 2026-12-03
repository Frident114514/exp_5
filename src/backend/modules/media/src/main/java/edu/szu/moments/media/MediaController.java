package edu.szu.moments.media;

import edu.szu.moments.media.MediaModels.*;
import edu.szu.moments.posts.ApiResponse;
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
    private final MediaStorage storage;

    public MediaController(MediaService service, MediaStorage storage) {
        this.service = service;
        this.storage = storage;
    }

    @PostMapping(value = "/media", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<UploadedMedia> upload(@RequestParam(value = "file", required = false) MultipartFile file) {
        return ApiResponse.ok(service.upload(file));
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

    @GetMapping("/media/{mediaId}/thumbnail")
    public ResponseEntity<byte[]> thumbnail(@PathVariable long mediaId) {
        ThumbnailResult thumb = service.readPublishedThumbnail(mediaId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(thumb.mimeType()));
        headers.add(HttpHeaders.CONTENT_DISPOSITION, "inline");
        headers.setCacheControl("public, max-age=300");
        headers.setContentLength(thumb.content().length);
        return new ResponseEntity<>(thumb.content(), headers, HttpStatus.OK);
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
        headers.setCacheControl("public, max-age=60");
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
