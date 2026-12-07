package com.jkbootup.feed.api;

import com.jkbootup.feed.FeedProperties;
import com.jkbootup.feed.core.TokenService;
import com.jkbootup.feed.service.FeedService;
import com.jkbootup.feed.service.FeedService.ApiException;
import com.jkbootup.feed.store.FeedStore;
import com.jkbootup.feed.store.FeedStore.Post;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class FeedController {
    record TokenRequest(String userId) {}
    record PostRequest(String body) {}
    record FollowRequest(String followee) {}
    /** Ids are strings: a 64-bit id does not survive a JavaScript number. */
    record PostView(String id, String author, String body, Instant createdAt) {}
    record PageView(List<PostView> posts, String nextCursor) {}

    private final TokenService tokens;
    private final FeedService feed;
    private final FeedStore store;
    private final FeedProperties props;

    FeedController(TokenService tokens, FeedService feed, FeedStore store, FeedProperties props) {
        this.tokens = tokens;
        this.feed = feed;
        this.store = store;
        this.props = props;
    }

    private String user(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        return tokens.verify(h != null && h.startsWith("Bearer ") ? h.substring(7).strip() : null).orElseThrow(() -> new ApiException(401, "UNAUTHENTICATED", "a valid bearer token is required"));
    }

    private static Long cursor(String c) {
        if (c == null || c.isEmpty()) return null;
        try {
            long v = Long.parseLong(c);
            if (v <= 0) throw new NumberFormatException();
            return v;
        } catch (NumberFormatException e) {
            throw new ApiException(400, "INVALID_CURSOR", "cursor must be a value returned as nextCursor");
        }
    }

    private static PostView view(Post p) { return new PostView(Long.toString(p.id()), p.author(), p.body(), p.createdAt()); }

    private static PageView view(FeedService.Page p) { return new PageView(p.posts().stream().map(FeedController::view).toList(), p.nextCursor() == null ? null : Long.toString(p.nextCursor())); }

    @PostMapping("/dev/token")
    Map<String, String> devToken(@RequestBody TokenRequest r) {
        if (!props.devTokens()) throw new ApiException(404, "NOT_FOUND", "not found");
        if (r.userId() == null || !TokenService.USER.matcher(r.userId()).matches()) throw new ApiException(400, "INVALID_USER", "userId is 1-64 characters of A-Z a-z 0-9 . _ @ -");
        return Map.of("token", tokens.issue(r.userId()));
    }

    @PostMapping("/posts")
    ResponseEntity<PostView> post(HttpServletRequest req, @RequestBody PostRequest b) {
        Post p = feed.post(user(req), b.body());
        return ResponseEntity.status(HttpStatus.CREATED).location(URI.create("/api/v1/posts/" + p.id())).body(view(p));
    }

    @DeleteMapping("/posts/{id}")
    ResponseEntity<Void> delete(HttpServletRequest req, @PathVariable String id) {
        long pid = cursorStrict(id);
        return feed.deletePost(user(req), pid) ? ResponseEntity.noContent().build() : ResponseEntity.status(404).build();
    }

    private static long cursorStrict(String id) {
        Long v = cursor(id);
        if (v == null) throw new ApiException(400, "INVALID_ID", "invalid id");
        return v;
    }

    @GetMapping("/feed")
    PageView feed(HttpServletRequest req, @RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) String cursor) {
        return view(feed.feed(user(req), cursor(cursor), limit));
    }

    @GetMapping("/users/{id}/posts")
    PageView profile(HttpServletRequest req, @PathVariable String id, @RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) String cursor) {
        user(req);
        return view(feed.profile(id, cursor(cursor), limit));
    }

    @GetMapping("/users/{id}")
    Map<String, Object> profileInfo(HttpServletRequest req, @PathVariable String id) {
        user(req);
        int followers = store.followerCount(id);
        return Map.of("id", id, "followers", followers, "following", store.followingCount(id), "celebrity", feed.isCelebrity(followers));
    }

    @PostMapping("/follows")
    ResponseEntity<Void> follow(HttpServletRequest req, @RequestBody FollowRequest b) {
        if (b.followee() == null || !TokenService.USER.matcher(b.followee()).matches()) throw new ApiException(400, "INVALID_USER", "followee is required");
        feed.follow(user(req), b.followee());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/follows/{followee}")
    ResponseEntity<Void> unfollow(HttpServletRequest req, @PathVariable String followee) {
        feed.unfollow(user(req), followee);
        return ResponseEntity.noContent().build();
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
