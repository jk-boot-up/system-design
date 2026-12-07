package com.jkbootup.sync.service;

import com.jkbootup.sync.SyncProperties;
import com.jkbootup.sync.core.Paths;
import com.jkbootup.sync.storage.ChunkStore;
import com.jkbootup.sync.store.SyncStore;
import com.jkbootup.sync.store.SyncStore.Change;
import com.jkbootup.sync.store.SyncStore.File;
import com.jkbootup.sync.store.SyncStore.Version;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SyncService {
    private static final Logger log = LoggerFactory.getLogger(SyncService.class);
    public static final String EMPTY_MANIFEST = sha256("".getBytes(StandardCharsets.UTF_8));

    public static final class ApiException extends RuntimeException {
        public final int status;
        public final String code;
        public final Map<String, Object> extra;

        public ApiException(int status, String code, String message) { this(status, code, message, Map.of()); }

        public ApiException(int status, String code, String message, Map<String, Object> extra) {
            super(message);
            this.status = status;
            this.code = code;
            this.extra = extra;
        }
    }

    public record ChunkRef(String hash, int size) {}

    /** @param conflict true if the content was saved as a separate "conflicted copy" because the file had changed since the client's base version */
    public record CommitResult(String path, int version, long size, boolean conflict, boolean unchanged, String requestedPath) {}

    private final SyncStore store;
    private final ChunkStore chunks;
    private final SyncProperties props;
    private final Clock clock;
    private final TransactionTemplate tx;

    public SyncService(SyncStore store, ChunkStore chunks, SyncProperties props, Clock clock, TransactionTemplate tx) {
        this.store = store;
        this.chunks = chunks;
        this.props = props;
        this.clock = clock;
        this.tx = tx;
    }

    public static String sha256(byte[] b) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static String manifest(List<ChunkRef> refs) {
        return sha256(String.join(",", refs.stream().map(ChunkRef::hash).toList()).getBytes(StandardCharsets.UTF_8));
    }

    private static String path(String raw) {
        try { return Paths.normalize(raw); } catch (IllegalArgumentException e) { throw new ApiException(400, "INVALID_PATH", e.getMessage()); }
    }

    private static String device(String d) {
        if (d == null || !Paths.DEVICE.matcher(d).matches()) throw new ApiException(400, "INVALID_DEVICE", "deviceId is 1-32 characters of A-Z a-z 0-9 . _ -");
        return d;
    }

    // ---- chunks
    public List<String> missing(String owner, List<String> hashes) {
        if (hashes == null || hashes.size() > 5000) throw new ApiException(400, "INVALID_REQUEST", "send 0-5000 hashes");
        for (String h : hashes) if (h == null || !h.matches("[0-9a-f]{64}")) throw new ApiException(400, "INVALID_HASH", "a hash is 64 lowercase hex characters");
        List<String> have = store.owned(owner, hashes);
        return new LinkedHashSet<>(hashes).stream().filter(h -> !have.contains(h)).toList();
    }

    /** Stores a chunk after checking the bytes really hash to the name. The same bytes from another user cost no storage but still must be sent: that is the proof the user has them. */
    public void putChunk(String owner, String hash, byte[] bytes) {
        if (hash == null || !hash.matches("[0-9a-f]{64}")) throw new ApiException(400, "INVALID_HASH", "a hash is 64 lowercase hex characters");
        if (bytes.length == 0 || bytes.length > props.maxChunkBytes()) throw new ApiException(413, "BAD_CHUNK_SIZE", "a chunk is 1 to " + props.maxChunkBytes() + " bytes");
        if (!sha256(bytes).equals(hash)) throw new ApiException(400, "HASH_MISMATCH", "the bytes do not hash to " + hash);
        tx.executeWithoutResult(s -> {
            store.gcLockShared();
            try {
                if (!store.chunkExists(hash)) chunks.put(hash, bytes);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            store.recordChunk(owner, hash, bytes.length, clock.instant());
        });
    }

    public byte[] getChunk(String owner, String hash) {
        if (hash == null || !hash.matches("[0-9a-f]{64}") || !store.owns(owner, hash)) throw new ApiException(404, "CHUNK_NOT_FOUND", "no such chunk");
        try {
            return chunks.get(hash).orElseThrow(() -> new ApiException(500, "CHUNK_LOST", "the chunk is missing from storage"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---- commit
    /**
     * Makes {@code refs} the next version of {@code rawPath}. {@code base} is the version the client edited (null: it believes the file does not exist).
     * If the file is no longer at that version, someone else changed it: the first commit wins and this content is saved as a conflicted copy, never lost.
     */
    public CommitResult commit(String owner, String rawPath, Integer base, String deviceId, List<ChunkRef> refs) {
        String path = path(rawPath);
        String device = device(deviceId);
        if (refs == null) throw new ApiException(400, "INVALID_REQUEST", "chunks is required (empty for an empty file)");
        if (refs.size() > props.maxChunksPerFile()) throw new ApiException(400, "TOO_MANY_CHUNKS", "at most " + props.maxChunksPerFile() + " chunks per file");
        long size = 0;
        for (ChunkRef r : refs) {
            if (r == null || r.hash() == null || !r.hash().matches("[0-9a-f]{64}")) throw new ApiException(400, "INVALID_HASH", "a hash is 64 lowercase hex characters");
            if (r.size() < 1 || r.size() > props.maxChunkBytes()) throw new ApiException(400, "BAD_CHUNK_SIZE", "a chunk is 1 to " + props.maxChunkBytes() + " bytes");
            size += r.size();
        }
        if (size > props.maxFileBytes()) throw new ApiException(413, "TOO_LARGE", "a file may be at most " + props.maxFileBytes() + " bytes");
        String manifest = refs.isEmpty() ? EMPTY_MANIFEST : manifest(refs);
        long total = size;
        return tx.execute(s -> {
            store.gcLockShared();
            Instant now = clock.instant();
            store.lockAccount(owner, now);
            List<String> distinct = new ArrayList<>(new LinkedHashSet<>(refs.stream().map(ChunkRef::hash).toList()));
            if (!distinct.isEmpty()) {
                List<String> have = store.owned(owner, distinct);
                List<String> missing = distinct.stream().filter(h -> !have.contains(h)).toList();
                if (!missing.isEmpty()) throw new ApiException(422, "MISSING_CHUNKS", missing.size() + " chunks have not been uploaded", Map.of("missing", missing));
                store.touchChunks(distinct, now);
            }
            Optional<File> existing = store.file(owner, path);
            if (existing.isPresent()) {
                File f = existing.get();
                if (!f.deleted() && f.manifestHash().equals(manifest)) return new CommitResult(path, f.currentVersion(), f.size(), false, true, path);   // same content: a retried commit, or nothing to do
                boolean based = f.deleted() ? (base == null || base == f.currentVersion()) : (base != null && base == f.currentVersion());
                if (!based) return conflictedCopy(owner, path, device, refs, manifest, total, now);
            } else if (base != null) {
                throw new ApiException(404, "FILE_NOT_FOUND", "there is no file at " + path + " to base a change on");
            }
            int v = write(owner, existing, path, refs, manifest, total, false, device, now);
            return new CommitResult(path, v, total, false, false, path);
        });
    }

    private CommitResult conflictedCopy(String owner, String path, String device, List<ChunkRef> refs, String manifest, long size, Instant now) {
        for (int attempt = 1; attempt < 1000; attempt++) {
            String copy = Paths.conflictedCopy(path, device, now.atZone(ZoneOffset.UTC).toLocalDate(), attempt);
            Optional<File> taken = store.file(owner, copy);
            if (taken.isPresent() && !taken.get().deleted()) {
                if (taken.get().manifestHash().equals(manifest)) return new CommitResult(copy, taken.get().currentVersion(), size, true, true, path);   // a retried conflict
                continue;
            }
            int v = write(owner, taken, copy, refs, manifest, size, false, device, now);
            return new CommitResult(copy, v, size, true, false, path);
        }
        throw new ApiException(409, "TOO_MANY_CONFLICTS", "too many conflicted copies of this file; resolve them first");
    }

    /** Writes the next version of a path and the journal entry. Returns the version number. Call inside the transaction, with the account locked. */
    private int write(String owner, Optional<File> existing, String path, List<ChunkRef> refs, String manifest, long size, boolean deleted, String device, Instant now) {
        int version = existing.map(f -> f.currentVersion() + 1).orElse(1);
        String id = existing.map(File::id).orElseGet(() -> UUID.randomUUID().toString());
        if (existing.isPresent()) store.updateFile(id, version, deleted, size, manifest, now);
        else store.insertFile(id, owner, path, version, deleted, size, manifest, now);
        store.insertVersion(id, version, size, manifest, refs.stream().map(ChunkRef::hash).toList(), refs.stream().map(ChunkRef::size).toList(), deleted, device, now);
        store.addChange(owner, store.nextSeq(owner), path, version, deleted, size, manifest, now);
        store.pruneVersions(id, props.keepVersions());
        return version;
    }

    public CommitResult delete(String owner, String rawPath, int base, String deviceId) {
        String path = path(rawPath);
        String device = device(deviceId);
        return tx.execute(s -> {
            store.gcLockShared();
            Instant now = clock.instant();
            store.lockAccount(owner, now);
            File f = store.file(owner, path).orElseThrow(() -> new ApiException(404, "FILE_NOT_FOUND", "no such file"));
            if (f.deleted()) return new CommitResult(path, f.currentVersion(), 0, false, true, path);
            if (f.currentVersion() != base) throw new ApiException(409, "VERSION_CONFLICT", "the file changed after version " + base + "; the edit wins, the delete is refused", Map.of("currentVersion", f.currentVersion()));
            int v = write(owner, Optional.of(f), path, List.of(), EMPTY_MANIFEST, 0, true, device, now);
            return new CommitResult(path, v, 0, false, false, path);
        });
    }

    /** Renames without moving data: the new path gets the old manifest. */
    public CommitResult move(String owner, String rawFrom, String rawTo, int base, String deviceId) {
        String from = path(rawFrom), to = path(rawTo);
        String device = device(deviceId);
        if (from.equals(to)) throw new ApiException(400, "INVALID_PATH", "from and to are the same");
        return tx.execute(s -> {
            store.gcLockShared();
            Instant now = clock.instant();
            store.lockAccount(owner, now);
            File src = store.file(owner, from).filter(f -> !f.deleted()).orElseThrow(() -> new ApiException(404, "FILE_NOT_FOUND", "no such file"));
            if (src.currentVersion() != base) throw new ApiException(409, "VERSION_CONFLICT", "the file changed after version " + base, Map.of("currentVersion", src.currentVersion()));
            Optional<File> dst = store.file(owner, to);
            if (dst.isPresent() && !dst.get().deleted()) throw new ApiException(409, "TARGET_EXISTS", "a file already exists at " + to);
            Version v = store.version(src.id(), src.currentVersion()).orElseThrow();
            List<ChunkRef> refs = new ArrayList<>();
            for (int i = 0; i < v.hashes().size(); i++) refs.add(new ChunkRef(v.hashes().get(i), v.sizes().get(i)));
            int nv = write(owner, dst, to, refs, v.manifestHash(), v.size(), false, device, now);
            write(owner, Optional.of(src), from, List.of(), EMPTY_MANIFEST, 0, true, device, now);
            return new CommitResult(to, nv, v.size(), false, false, to);
        });
    }

    /** Makes an old version current again, as a new version (history is never rewritten). */
    public CommitResult restore(String owner, String rawPath, int version, String deviceId) {
        String path = path(rawPath);
        String device = device(deviceId);
        return tx.execute(s -> {
            store.gcLockShared();
            Instant now = clock.instant();
            store.lockAccount(owner, now);
            File f = store.file(owner, path).orElseThrow(() -> new ApiException(404, "FILE_NOT_FOUND", "no such file"));
            Version old = store.version(f.id(), version).orElseThrow(() -> new ApiException(404, "VERSION_NOT_FOUND", "that version no longer exists (only the last " + props.keepVersions() + " are kept)"));
            if (old.deleted()) throw new ApiException(409, "VERSION_IS_DELETE", "that version is a deletion");
            List<ChunkRef> refs = new ArrayList<>();
            for (int i = 0; i < old.hashes().size(); i++) refs.add(new ChunkRef(old.hashes().get(i), old.sizes().get(i)));
            int nv = write(owner, Optional.of(f), path, refs, old.manifestHash(), old.size(), false, device, now);
            return new CommitResult(path, nv, old.size(), false, false, path);
        });
    }

    // ---- reading
    public record FileInfo(File file, Version version) {}

    public FileInfo info(String owner, String rawPath, Integer version) {
        String path = path(rawPath);
        File f = store.file(owner, path).orElseThrow(() -> new ApiException(404, "FILE_NOT_FOUND", "no such file"));
        int want = version == null ? f.currentVersion() : version;
        Version v = store.version(f.id(), want).orElseThrow(() -> new ApiException(404, "VERSION_NOT_FOUND", "no such version"));
        if (version == null && f.deleted()) throw new ApiException(404, "FILE_NOT_FOUND", "this file was deleted");
        return new FileInfo(f, v);
    }

    public List<Version> versions(String owner, String rawPath) {
        String path = path(rawPath);
        File f = store.file(owner, path).orElseThrow(() -> new ApiException(404, "FILE_NOT_FOUND", "no such file"));
        return store.versions(f.id());
    }

    public List<File> list(String owner, String prefix) {
        String p = prefix == null || prefix.isEmpty() ? "/" : prefix;
        if (!p.startsWith("/")) throw new ApiException(400, "INVALID_PATH", "prefix must start with /");
        return store.list(owner, p, 1000);
    }

    public record Changes(List<Change> changes, long nextCursor, boolean hasMore) {}

    /** Changes after {@code cursor}. With {@code waitSeconds} > 0 the call holds the request open until something changes (long poll), so devices learn of edits within a second without hammering the server. */
    public Changes changes(String owner, long cursor, int limit, int waitSeconds) {
        if (cursor < 0) throw new ApiException(400, "INVALID_CURSOR", "cursor must be 0 or more");
        int lim = Math.max(1, Math.min(limit, 1000));
        long deadline = System.nanoTime() + Duration.ofSeconds(Math.max(0, Math.min(waitSeconds, 30))).toNanos();
        while (true) {
            List<Change> list = store.changes(owner, cursor, lim + 1);
            if (!list.isEmpty() || System.nanoTime() >= deadline) {
                boolean more = list.size() > lim;
                List<Change> page = more ? list.subList(0, lim) : list;
                return new Changes(page, page.isEmpty() ? cursor : page.get(page.size() - 1).seq(), more);
            }
            try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new ApiException(503, "INTERRUPTED", "interrupted"); }
        }
    }

    public SyncStore.Stats stats(String user) {
        if (!props.adminUsers().contains(user)) throw new ApiException(403, "NOT_ADMIN", "administrators only");
        return store.stats();
    }

    public long usage(String owner) { return store.logicalBytes(owner); }

    // ---- garbage collection
    @Scheduled(fixedDelayString = "${sync.gc-interval:10m}", initialDelayString = "${sync.gc-interval:10m}")
    void gcTick() {
        if (props.gcEnabled()) gc(clock.instant().minus(props.gcGrace()));
    }

    /** Deletes chunks that no version references and nobody has used since {@code cutoff}. Excludes commits and uploads while it runs (an advisory lock), so it can never remove a chunk a commit is about to reference. */
    public int gc(Instant cutoff) {
        try {
            List<String> gone = tx.execute(s -> {
                store.gcLockExclusive();
                List<String> hashes = store.collectGarbage(cutoff);
                for (String h : hashes) {
                    try { chunks.delete(h); } catch (IOException | RuntimeException e) { log.warn("could not delete chunk {}: {}", h, e.toString()); }   // an orphan blob wastes space, nothing more
                }
                return hashes;
            });
            if (!gone.isEmpty()) log.info("collected {} chunks", gone.size());
            return gone.size();
        } catch (RuntimeException e) {
            log.warn("gc: {}", e.toString());
            return 0;
        }
    }
}
