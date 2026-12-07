package com.jkbootup.kvstore.node;

import com.jkbootup.kvstore.core.Coordinator;
import com.jkbootup.kvstore.core.QuorumNotReachedException;
import com.jkbootup.kvstore.core.VectorClock;
import com.jkbootup.kvstore.core.Versioned;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.annotation.RestController;

/**
 * Client API. Any node answers any request: it coordinates the replicas itself. {@code context} is an opaque token returned by
 * GET; pass it back on the next PUT/DELETE of that key so the store knows which versions the client had seen.
 */
@RestController
@RequestMapping("/api/v1/kv")
class KvController {
    static final Pattern KEY = Pattern.compile("[A-Za-z0-9:._-]{1,256}");
    static final int MAX_VALUE_CHARS = 1_048_576;

    record PutRequest(String value, String context, Long ttlSeconds) {}
    record Version(String value, long writtenAtMs) {}
    record GetResponse(String key, List<Version> versions, String context, boolean conflict) {}
    record PutResponse(String key, String context, int replicaAcks, int hintedAcks) {}

    private final Coordinator coordinator;

    KvController(Coordinator coordinator) {
        this.coordinator = coordinator;
    }

    @PutMapping("/{key}")
    ResponseEntity<?> put(@PathVariable String key, @RequestBody PutRequest body) {
        if (!KEY.matcher(key).matches()) return problem(400, "INVALID_KEY", "key must be 1-256 characters of A-Z a-z 0-9 : . _ -");
        if (body == null || body.value() == null) return problem(400, "INVALID_VALUE", "value is required (use DELETE to remove a key)");
        if (body.value().length() > MAX_VALUE_CHARS) return problem(413, "VALUE_TOO_LARGE", "value is limited to " + MAX_VALUE_CHARS + " characters");
        if (body.ttlSeconds() != null && (body.ttlSeconds() < 1 || body.ttlSeconds() > 31_536_000L)) return problem(400, "INVALID_TTL", "ttlSeconds must be between 1 and 31536000");
        long ttlMs = body.ttlSeconds() == null ? 0 : body.ttlSeconds() * 1000;
        var r = coordinator.put(key, body.value(), context(body.context()), ttlMs);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new PutResponse(key, r.clock().encode(), r.replicaAcks(), r.hintedAcks()));
    }

    @GetMapping("/{key}")
    ResponseEntity<?> get(@PathVariable String key) {
        if (!KEY.matcher(key).matches()) return problem(400, "INVALID_KEY", "key must be 1-256 characters of A-Z a-z 0-9 : . _ -");
        var r = coordinator.get(key);
        if (r.versions().isEmpty()) return problem(404, "KEY_NOT_FOUND", "no such key");
        List<Version> versions = r.versions().stream().map(v -> new Version(v.value(), v.writtenAtMs())).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new GetResponse(key, versions, r.context().encode(), versions.size() > 1));
    }

    @DeleteMapping("/{key}")
    ResponseEntity<?> delete(@PathVariable String key, @RequestParam(required = false) String context) {
        if (!KEY.matcher(key).matches()) return problem(400, "INVALID_KEY", "key must be 1-256 characters of A-Z a-z 0-9 : . _ -");
        coordinator.put(key, null, context(context), 0);
        return ResponseEntity.noContent().build();
    }

    private static VectorClock context(String encoded) {
        try {
            return VectorClock.decode(encoded);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("context is not valid");
        }
    }

    @ExceptionHandler(QuorumNotReachedException.class)
    ResponseEntity<ProblemDetail> quorum(QuorumNotReachedException e) {
        return ResponseEntity.status(503).header(HttpHeaders.RETRY_AFTER, "1").body(problemBody(503, "QUORUM_NOT_REACHED", e.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ProblemDetail> bad(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(problemBody(400, "INVALID_CONTEXT", e.getMessage()));
    }

    private static ResponseEntity<ProblemDetail> problem(int status, String code, String detail) {
        return ResponseEntity.status(status).body(problemBody(status, code, detail));
    }

    private static ProblemDetail problemBody(int status, String code, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
        p.setTitle(code);
        p.setProperty("code", code);
        return p;
    }
}
