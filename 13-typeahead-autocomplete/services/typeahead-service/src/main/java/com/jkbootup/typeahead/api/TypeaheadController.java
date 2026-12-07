package com.jkbootup.typeahead.api;

import com.jkbootup.typeahead.TypeaheadProperties;
import com.jkbootup.typeahead.core.QueryText;
import com.jkbootup.typeahead.core.TokenService;
import com.jkbootup.typeahead.core.Trie;
import com.jkbootup.typeahead.service.IngestService;
import com.jkbootup.typeahead.service.SnapshotService;
import com.jkbootup.typeahead.store.QueryStore;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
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
class TypeaheadController {
    static final class ApiException extends RuntimeException {
        final int status;
        final String code;

        ApiException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }

    record TokenRequest(String userId) {}
    record SearchRequest(String q) {}
    record TermRequest(String term) {}
    record Suggestion(String text, double score) {}
    record SuggestView(String prefix, List<Suggestion> suggestions, String version) {}

    private final TokenService tokens;
    private final SnapshotService snapshots;
    private final IngestService ingest;
    private final QueryStore store;
    private final TypeaheadProperties props;
    private final Clock clock;

    TypeaheadController(TokenService tokens, SnapshotService snapshots, IngestService ingest, QueryStore store, TypeaheadProperties props, Clock clock) {
        this.tokens = tokens;
        this.snapshots = snapshots;
        this.ingest = ingest;
        this.store = store;
        this.props = props;
        this.clock = clock;
    }

    private String user(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        return tokens.verify(h != null && h.startsWith("Bearer ") ? h.substring(7).strip() : null).orElseThrow(() -> new ApiException(401, "UNAUTHENTICATED", "a valid bearer token is required"));
    }

    private String admin(HttpServletRequest req) {
        String u = user(req);
        if (!props.adminUsers().contains(u)) throw new ApiException(403, "NOT_ADMIN", "administrators only");
        return u;
    }

    @PostMapping("/dev/token")
    Map<String, String> devToken(@RequestBody TokenRequest r) {
        if (!props.devTokens()) throw new ApiException(404, "NOT_FOUND", "not found");
        if (r.userId() == null || !TokenService.USER.matcher(r.userId()).matches()) throw new ApiException(400, "INVALID_USER", "userId is 1-64 characters of A-Z a-z 0-9 . _ @ -");
        return Map.of("token", tokens.issue(r.userId()));
    }

    /**
     * What the search box calls on every keystroke. Public and identical for everybody, so it is cacheable by browsers and the edge: the
     * response carries max-age and an ETag (the data version), and a repeat with If-None-Match is answered 304 without looking anything up.
     */
    @GetMapping("/suggest")
    ResponseEntity<SuggestView> suggest(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "10") int limit, @org.springframework.web.bind.annotation.RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String inm) {
        String prefix = QueryText.prefix(q, props.maxQueryLength()).orElseThrow(() -> new ApiException(400, "INVALID_QUERY", "the prefix may be at most " + props.maxQueryLength() + " characters"));
        if (limit < 1 || limit > props.maxK()) throw new ApiException(400, "INVALID_LIMIT", "limit is 1-" + props.maxK());
        SnapshotService.Snapshot snap = snapshots.current();
        String etag = "W/\"" + snap.version() + "\"";
        CacheControl cc = CacheControl.maxAge(props.cacheMaxAge()).cachePublic().staleWhileRevalidate(props.cacheMaxAge().multipliedBy(2));
        if (etag.equals(inm)) return ResponseEntity.status(HttpStatus.NOT_MODIFIED).cacheControl(cc).eTag(etag).build();
        List<Suggestion> list = snap.trie().suggest(prefix, limit).stream().map(h -> new Suggestion(h.text(), Math.round(h.score() * 100) / 100.0)).toList();
        return ResponseEntity.ok().cacheControl(cc).eTag(etag).header(HttpHeaders.VARY, "Accept-Encoding").body(new SuggestView(prefix, list, snap.version()));
    }

    /** A user submitted a search. Counted, not stored per user. */
    @PostMapping("/searches")
    ResponseEntity<Map<String, String>> search(HttpServletRequest req, @RequestBody SearchRequest r) {
        IngestService.Outcome o = ingest.record(user(req), r.q());
        return switch (o) {
            case INVALID -> throw new ApiException(400, "INVALID_QUERY", "the query is empty, longer than " + props.maxQueryLength() + " characters, or has no letter or digit");
            case THROTTLED -> throw new ApiException(429, "RATE_LIMITED", "too many searches; slow down");
            case DROPPED -> throw new ApiException(503, "BUSY", "the node is shedding new queries; try later");
            default -> ResponseEntity.accepted().body(Map.of("status", o == IngestService.Outcome.ACCEPTED ? "counted" : "ignored"));
        };
    }

    @PostMapping("/admin/blocked")
    ResponseEntity<Void> block(HttpServletRequest req, @RequestBody TermRequest r) {
        String by = admin(req);
        String term = QueryText.query(r.term(), props.maxQueryLength()).orElseThrow(() -> new ApiException(400, "INVALID_TERM", "not a usable term"));
        store.block(term, by, clock.instant());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/admin/blocked/{term}")
    ResponseEntity<Void> unblock(HttpServletRequest req, @PathVariable String term) {
        admin(req);
        String t = QueryText.query(term, props.maxQueryLength()).orElseThrow(() -> new ApiException(400, "INVALID_TERM", "not a usable term"));
        return store.unblock(t) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    /** Flush the counts of this node and rebuild its trie now (normally both happen every few seconds). */
    @PostMapping("/admin/rebuild")
    Map<String, Object> rebuild(HttpServletRequest req) {
        admin(req);
        int flushed = ingest.flush();
        SnapshotService.Snapshot s = snapshots.rebuild();
        return Map.of("flushedQueries", flushed, "queries", s.trie().size(), "version", s.version(), "builtAt", s.builtAt().toString());
    }

    @GetMapping("/admin/stats")
    Map<String, Object> stats(HttpServletRequest req) {
        admin(req);
        SnapshotService.Snapshot s = snapshots.current();
        return Map.of("queries", s.trie().size(), "version", s.version(), "builtAt", s.builtAt().toString(), "buffered", ingest.buffered(), "dropped", ingest.dropped.get(), "rows", store.rows());
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> api(ApiException e) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(e.status), e.getMessage());
        p.setTitle(e.code);
        p.setProperty("code", e.code);
        return ResponseEntity.status(e.status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(p);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> unreadable(Exception e) { return api(new ApiException(400, "INVALID_REQUEST", "the request body is missing or not valid JSON for this endpoint")); }

    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    ResponseEntity<ProblemDetail> badParam(Exception e) { return api(new ApiException(400, "INVALID_REQUEST", "a parameter has the wrong type")); }
}
