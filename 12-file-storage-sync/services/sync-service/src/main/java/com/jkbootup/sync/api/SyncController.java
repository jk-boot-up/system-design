package com.jkbootup.sync.api;

import com.jkbootup.sync.SyncProperties;
import com.jkbootup.sync.core.TokenService;
import com.jkbootup.sync.service.SyncService;
import com.jkbootup.sync.service.SyncService.ApiException;
import com.jkbootup.sync.service.SyncService.ChunkRef;
import com.jkbootup.sync.service.SyncService.CommitResult;
import com.jkbootup.sync.store.SyncStore;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class SyncController {
    record TokenRequest(String userId) {}
    record MissingRequest(List<String> hashes) {}
    record CommitRequest(String path, Integer baseVersion, String deviceId, List<ChunkRef> chunks) {}
    record DeleteRequest(String path, Integer baseVersion, String deviceId) {}
    record MoveRequest(String from, String to, Integer baseVersion, String deviceId) {}
    record RestoreRequest(String path, Integer version, String deviceId) {}
    record CommitView(String path, int version, long size, boolean conflict, boolean unchanged, String requestedPath) {}
    record FileView(String path, int version, boolean deleted, long size, String manifestHash, Instant updatedAt) {}
    record ManifestView(String path, int version, long size, boolean deleted, String manifestHash, List<ChunkRef> chunks, String device, Instant createdAt) {}
    record VersionView(int version, long size, boolean deleted, String device, Instant createdAt) {}
    record ChangeView(long seq, String path, int version, boolean deleted, long size, Instant at) {}
    record ChangesView(List<ChangeView> changes, long nextCursor, boolean hasMore) {}

    private final TokenService tokens;
    private final SyncService service;
    private final SyncProperties props;

    SyncController(TokenService tokens, SyncService service, SyncProperties props) {
        this.tokens = tokens;
        this.service = service;
        this.props = props;
    }

    private String user(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        return tokens.verify(h != null && h.startsWith("Bearer ") ? h.substring(7).strip() : null).orElseThrow(() -> new ApiException(401, "UNAUTHENTICATED", "a valid bearer token is required"));
    }

    private static ResponseEntity<CommitView> commitView(CommitResult r) {
        return ResponseEntity.status(r.unchanged() ? 200 : r.conflict() ? 202 : 201).body(new CommitView(r.path(), r.version(), r.size(), r.conflict(), r.unchanged(), r.requestedPath()));
    }

    @PostMapping("/dev/token")
    Map<String, String> devToken(@RequestBody TokenRequest r) {
        if (!props.devTokens()) throw new ApiException(404, "NOT_FOUND", "not found");
        if (r.userId() == null || !TokenService.USER.matcher(r.userId()).matches()) throw new ApiException(400, "INVALID_USER", "userId is 1-64 characters of A-Z a-z 0-9 . _ @ -");
        return Map.of("token", tokens.issue(r.userId()));
    }

    // ---- chunks
    @PostMapping("/chunks/missing")
    Map<String, List<String>> missing(HttpServletRequest req, @RequestBody MissingRequest r) { return Map.of("missing", service.missing(user(req), r.hashes())); }

    @PutMapping("/chunks/{hash}")
    ResponseEntity<Void> putChunk(HttpServletRequest req, @PathVariable String hash) throws IOException {
        String u = user(req);
        if (req.getContentLengthLong() > props.maxChunkBytes()) throw new ApiException(413, "BAD_CHUNK_SIZE", "a chunk is at most " + props.maxChunkBytes() + " bytes");
        byte[] body = req.getInputStream().readNBytes(props.maxChunkBytes() + 1);
        service.putChunk(u, hash, body);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/chunks/{hash}")
    ResponseEntity<byte[]> getChunk(HttpServletRequest req, @PathVariable String hash) {
        byte[] b = service.getChunk(user(req), hash);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).header("Cache-Control", "private, max-age=31536000, immutable").body(b);
    }

    // ---- files
    @PostMapping("/files/commit")
    ResponseEntity<CommitView> commit(HttpServletRequest req, @RequestBody CommitRequest r) { return commitView(service.commit(user(req), r.path(), r.baseVersion(), r.deviceId(), r.chunks())); }

    @PostMapping("/files/delete")
    ResponseEntity<CommitView> delete(HttpServletRequest req, @RequestBody DeleteRequest r) {
        if (r.baseVersion() == null) throw new ApiException(400, "INVALID_REQUEST", "baseVersion is required");
        return commitView(service.delete(user(req), r.path(), r.baseVersion(), r.deviceId()));
    }

    @PostMapping("/files/move")
    ResponseEntity<CommitView> move(HttpServletRequest req, @RequestBody MoveRequest r) {
        if (r.baseVersion() == null) throw new ApiException(400, "INVALID_REQUEST", "baseVersion is required");
        return commitView(service.move(user(req), r.from(), r.to(), r.baseVersion(), r.deviceId()));
    }

    @PostMapping("/files/restore")
    ResponseEntity<CommitView> restore(HttpServletRequest req, @RequestBody RestoreRequest r) {
        if (r.version() == null) throw new ApiException(400, "INVALID_REQUEST", "version is required");
        return commitView(service.restore(user(req), r.path(), r.version(), r.deviceId()));
    }

    @GetMapping("/files/meta")
    ManifestView meta(HttpServletRequest req, @RequestParam String path, @RequestParam(required = false) Integer version) {
        var i = service.info(user(req), path, version);
        var v = i.version();
        List<ChunkRef> refs = new java.util.ArrayList<>();
        for (int k = 0; k < v.hashes().size(); k++) refs.add(new ChunkRef(v.hashes().get(k), v.sizes().get(k)));
        return new ManifestView(i.file().path(), v.version(), v.size(), v.deleted(), v.manifestHash(), refs, v.device(), v.createdAt());
    }

    @GetMapping("/files/versions")
    List<VersionView> versions(HttpServletRequest req, @RequestParam String path) {
        return service.versions(user(req), path).stream().map(v -> new VersionView(v.version(), v.size(), v.deleted(), v.device(), v.createdAt())).toList();
    }

    @GetMapping("/files")
    List<FileView> list(HttpServletRequest req, @RequestParam(required = false) String prefix) {
        return service.list(user(req), prefix).stream().map(f -> new FileView(f.path(), f.currentVersion(), f.deleted(), f.size(), f.manifestHash(), f.updatedAt())).toList();
    }

    @GetMapping("/changes")
    ChangesView changes(HttpServletRequest req, @RequestParam(defaultValue = "0") long cursor, @RequestParam(defaultValue = "100") int limit, @RequestParam(defaultValue = "0") int wait) {
        var c = service.changes(user(req), cursor, limit, wait);
        return new ChangesView(c.changes().stream().map(x -> new ChangeView(x.seq(), x.path(), x.version(), x.deleted(), x.size(), x.createdAt())).toList(), c.nextCursor(), c.hasMore());
    }

    @GetMapping("/usage")
    Map<String, Long> usage(HttpServletRequest req) { return Map.of("logicalBytes", service.usage(user(req))); }

    @GetMapping("/stats")
    SyncStore.Stats stats(HttpServletRequest req) { return service.stats(user(req)); }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> api(ApiException e) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(e.status), e.getMessage());
        p.setTitle(e.code);
        p.setProperty("code", e.code);
        e.extra.forEach(p::setProperty);
        return ResponseEntity.status(e.status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(p);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> unreadable(Exception e) { return api(new ApiException(400, "INVALID_REQUEST", "the request body is missing or not valid JSON for this endpoint")); }
}
