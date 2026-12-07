package com.jkbootup.video.api;

import com.jkbootup.video.VideoProperties;
import com.jkbootup.video.core.TokenService;
import com.jkbootup.video.service.VideoService;
import com.jkbootup.video.service.VideoService.ApiException;
import com.jkbootup.video.service.VideoStore.Video;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class VideoController {
    record TokenRequest(String userId) {}
    record CreateRequest(String title) {}
    record VideoView(String id, String title, String status, Long sourceBytes, Integer width, Integer height, Double durationSeconds, List<String> renditions,
                     String playbackUrl, String posterUrl, String error, Instant createdAt) {}

    private final TokenService tokens;
    private final VideoService videos;
    private final VideoProperties props;

    VideoController(TokenService tokens, VideoService videos, VideoProperties props) {
        this.tokens = tokens;
        this.videos = videos;
        this.props = props;
    }

    private String user(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        return tokens.verify(h != null && h.startsWith("Bearer ") ? h.substring(7).strip() : null).orElseThrow(() -> new ApiException(401, "UNAUTHENTICATED", "a valid bearer token is required"));
    }

    private static VideoView view(Video v) {
        boolean ready = v.status().equals("READY");
        return new VideoView(v.id(), v.title(), v.status(), v.sourceBytes(), v.width(), v.height(), v.durationS(), v.renditions() == null ? null : List.of(v.renditions().split(",")),
                ready ? "/api/v1/play/" + v.id() + "/master.m3u8" : null, ready ? "/api/v1/play/" + v.id() + "/poster.jpg" : null, v.error(), v.createdAt());
    }

    @PostMapping("/dev/token")
    Map<String, String> devToken(@RequestBody TokenRequest r) {
        if (!props.devTokens()) throw new ApiException(404, "NOT_FOUND", "not found");
        if (r.userId() == null || !TokenService.USER.matcher(r.userId()).matches()) throw new ApiException(400, "INVALID_USER", "userId is 1-64 characters of A-Z a-z 0-9 . _ @ -");
        return Map.of("token", tokens.issue(r.userId()));
    }

    @PostMapping("/videos")
    ResponseEntity<VideoView> create(HttpServletRequest req, @RequestBody CreateRequest r) {
        Video v = videos.create(user(req), r.title());
        return ResponseEntity.created(URI.create("/api/v1/videos/" + v.id())).body(view(v));
    }

    @PutMapping("/videos/{id}/source")
    ResponseEntity<VideoView> upload(HttpServletRequest req, @PathVariable String id) throws IOException {
        Video v = videos.upload(user(req), id, req.getInputStream(), req.getContentType(), req.getContentLengthLong());
        return ResponseEntity.accepted().body(view(v));
    }

    @GetMapping("/videos/{id}")
    VideoView get(@PathVariable String id) { return view(videos.view(id)); }

    @GetMapping("/videos")
    List<VideoView> mine(HttpServletRequest req) { return videos.mine(user(req)).stream().map(VideoController::view).toList(); }

    @DeleteMapping("/videos/{id}")
    ResponseEntity<Void> delete(HttpServletRequest req, @PathVariable String id) {
        videos.delete(user(req), id);
        return ResponseEntity.noContent().build();
    }

    /** What the CDN fetches. Segments never change once written (immutable, a year); playlists are cached for a short time. */
    @GetMapping({"/play/{id}/{file}", "/play/{id}/{rendition}/{file}"})
    ResponseEntity<InputStreamResource> play(@PathVariable String id, @PathVariable String file, @PathVariable(required = false) String rendition) {
        String path = rendition == null ? file : rendition + "/" + file;
        var blob = videos.playable(id, path).orElseThrow(() -> new ApiException(404, "NOT_FOUND", "not found"));
        boolean segment = path.endsWith(".ts");
        MediaType type = path.endsWith(".m3u8") ? MediaType.parseMediaType("application/vnd.apple.mpegurl") : segment ? MediaType.parseMediaType("video/mp2t") : MediaType.IMAGE_JPEG;
        CacheControl cc = segment ? CacheControl.maxAge(java.time.Duration.ofDays(365)).cachePublic().immutable() : CacheControl.maxAge(java.time.Duration.ofMinutes(5)).cachePublic();
        return ResponseEntity.ok().cacheControl(cc).contentType(type).contentLength(blob.length()).header("Accept-Ranges", "none").body(new InputStreamResource(blob.stream()));
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> api(ApiException e) { return problem(e.status, e.code, e.getMessage()); }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> unreadable(Exception e) { return problem(400, "INVALID_REQUEST", "the request body is missing or not valid JSON for this endpoint"); }

    private static ResponseEntity<ProblemDetail> problem(int status, String code, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
        p.setTitle(code);
        p.setProperty("code", code);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(p);
    }
}
