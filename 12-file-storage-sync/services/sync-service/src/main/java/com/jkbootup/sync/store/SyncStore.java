package com.jkbootup.sync.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All SQL. Everything that changes a user's files runs in one transaction that first locks the user's account row. */
@Repository
public class SyncStore {
    public record File(String id, String owner, String path, int currentVersion, boolean deleted, long size, String manifestHash, Instant updatedAt) {}
    public record Version(String fileId, int version, long size, String manifestHash, List<String> hashes, List<Integer> sizes, boolean deleted, String device, Instant createdAt) {}
    public record Change(long seq, String path, int version, boolean deleted, long size, String manifestHash, Instant createdAt) {}
    public record Stats(long chunks, long storedBytes, long versions, long files) {}

    private final JdbcClient db;

    public SyncStore(JdbcClient db) { this.db = db; }

    private static File file(ResultSet rs) throws SQLException {
        return new File(rs.getString("id"), rs.getString("owner"), rs.getString("path"), rs.getInt("current_version"), rs.getBoolean("deleted"), rs.getLong("size"), rs.getString("manifest_hash"), rs.getTimestamp("updated_at").toInstant());
    }

    private static Version version(ResultSet rs) throws SQLException {
        return new Version(rs.getString("file_id"), rs.getInt("version"), rs.getLong("size"), rs.getString("manifest_hash"), Arrays.asList((String[]) rs.getArray("hashes").getArray()),
                Arrays.asList((Integer[]) rs.getArray("sizes").getArray()), rs.getBoolean("deleted"), rs.getString("device"), rs.getTimestamp("created_at").toInstant());
    }

    // ---- account lock and journal
    public void lockAccount(String owner, Instant now) {
        db.sql("INSERT INTO accounts (owner, created_at) VALUES (:o, :now) ON CONFLICT DO NOTHING").param("o", owner).param("now", Timestamp.from(now)).update();
        db.sql("SELECT cursor FROM accounts WHERE owner = :o FOR UPDATE").param("o", owner).query(Long.class).single();
    }

    public long nextSeq(String owner) {
        return db.sql("UPDATE accounts SET cursor = cursor + 1 WHERE owner = :o RETURNING cursor").param("o", owner).query(Long.class).single();
    }

    public void addChange(String owner, long seq, String path, int version, boolean deleted, long size, String manifestHash, Instant now) {
        db.sql("INSERT INTO changes (owner, seq, path, version, deleted, size, manifest_hash, created_at) VALUES (:o, :s, :p, :v, :d, :z, :m, :now)")
                .param("o", owner).param("s", seq).param("p", path).param("v", version).param("d", deleted).param("z", size).param("m", manifestHash).param("now", Timestamp.from(now)).update();
    }

    public List<Change> changes(String owner, long after, int limit) {
        return db.sql("SELECT seq, path, version, deleted, size, manifest_hash, created_at FROM changes WHERE owner = :o AND seq > :a ORDER BY seq LIMIT :l")
                .param("o", owner).param("a", after).param("l", limit)
                .query((rs, i) -> new Change(rs.getLong("seq"), rs.getString("path"), rs.getInt("version"), rs.getBoolean("deleted"), rs.getLong("size"), rs.getString("manifest_hash"), rs.getTimestamp("created_at").toInstant())).list();
    }

    public long cursor(String owner) { return db.sql("SELECT cursor FROM accounts WHERE owner = :o").param("o", owner).query(Long.class).optional().orElse(0L); }

    // ---- chunks
    /** Which of these hashes has the user already proven they have? */
    public List<String> owned(String owner, List<String> hashes) {
        return db.sql("SELECT hash FROM owner_chunks WHERE owner = :o AND hash = ANY(:h)").param("o", owner).param("h", hashes.toArray(String[]::new)).query(String.class).list();
    }

    public boolean owns(String owner, String hash) {
        return db.sql("SELECT count(*) FROM owner_chunks WHERE owner = :o AND hash = :h").param("o", owner).param("h", hash).query(Long.class).single() > 0;
    }

    public boolean chunkExists(String hash) { return db.sql("SELECT count(*) FROM chunks WHERE hash = :h").param("h", hash).query(Long.class).single() > 0; }

    public void recordChunk(String owner, String hash, int size, Instant now) {
        db.sql("INSERT INTO chunks (hash, size, created_at, last_used_at) VALUES (:h, :z, :now, :now) ON CONFLICT (hash) DO UPDATE SET last_used_at = :now")
                .param("h", hash).param("z", size).param("now", Timestamp.from(now)).update();
        db.sql("INSERT INTO owner_chunks (owner, hash) VALUES (:o, :h) ON CONFLICT DO NOTHING").param("o", owner).param("h", hash).update();
    }

    public void touchChunks(List<String> hashes, Instant now) {
        db.sql("UPDATE chunks SET last_used_at = :now WHERE hash = ANY(:h)").param("now", Timestamp.from(now)).param("h", hashes.toArray(String[]::new)).update();
    }

    /** Deletes chunks no version references and nobody has used since {@code cutoff}; returns their hashes so the bytes can be removed. The caller holds the exclusive GC lock. */
    public List<String> collectGarbage(Instant cutoff) {
        return db.sql("DELETE FROM chunks c WHERE c.last_used_at < :cut AND NOT EXISTS (SELECT 1 FROM versions v WHERE v.hashes @> ARRAY[c.hash::text]) RETURNING c.hash")
                .param("cut", Timestamp.from(cutoff)).query(String.class).list();
    }

    public void gcLockExclusive() { db.sql("SELECT pg_advisory_xact_lock(7001)").query().singleRow(); }

    public void gcLockShared() { db.sql("SELECT pg_advisory_xact_lock_shared(7001)").query().singleRow(); }

    // ---- files and versions
    public Optional<File> file(String owner, String path) {
        return db.sql("SELECT * FROM files WHERE owner = :o AND path = :p").param("o", owner).param("p", path).query((rs, i) -> file(rs)).optional();
    }

    public List<File> list(String owner, String prefix, int limit) {
        return db.sql("SELECT * FROM files WHERE owner = :o AND NOT deleted AND path LIKE :p ESCAPE '\\' ORDER BY path LIMIT :l")
                .param("o", owner).param("p", prefix.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%").param("l", limit).query((rs, i) -> file(rs)).list();
    }

    public void insertFile(String id, String owner, String path, int version, boolean deleted, long size, String manifestHash, Instant now) {
        db.sql("INSERT INTO files (id, owner, path, current_version, deleted, size, manifest_hash, updated_at) VALUES (:id::uuid, :o, :p, :v, :d, :z, :m, :now)")
                .param("id", id).param("o", owner).param("p", path).param("v", version).param("d", deleted).param("z", size).param("m", manifestHash).param("now", Timestamp.from(now)).update();
    }

    public void updateFile(String id, int version, boolean deleted, long size, String manifestHash, Instant now) {
        db.sql("UPDATE files SET current_version = :v, deleted = :d, size = :z, manifest_hash = :m, updated_at = :now WHERE id = :id::uuid")
                .param("v", version).param("d", deleted).param("z", size).param("m", manifestHash).param("now", Timestamp.from(now)).param("id", id).update();
    }

    public void insertVersion(String fileId, int version, long size, String manifestHash, List<String> hashes, List<Integer> sizes, boolean deleted, String device, Instant now) {
        db.sql("INSERT INTO versions (file_id, version, size, manifest_hash, hashes, sizes, deleted, device, created_at) VALUES (:f::uuid, :v, :z, :m, :h, :s, :d, :dev, :now)")
                .param("f", fileId).param("v", version).param("z", size).param("m", manifestHash).param("h", hashes.toArray(String[]::new)).param("s", sizes.toArray(Integer[]::new))
                .param("d", deleted).param("dev", device).param("now", Timestamp.from(now)).update();
    }

    public Optional<Version> version(String fileId, int version) {
        return db.sql("SELECT * FROM versions WHERE file_id = :f::uuid AND version = :v").param("f", fileId).param("v", version).query((rs, i) -> version(rs)).optional();
    }

    public List<Version> versions(String fileId) {
        return db.sql("SELECT * FROM versions WHERE file_id = :f::uuid ORDER BY version DESC").param("f", fileId).query((rs, i) -> version(rs)).list();
    }

    public int pruneVersions(String fileId, int keep) {
        return db.sql("DELETE FROM versions WHERE file_id = :f::uuid AND version <= (SELECT max(version) FROM versions WHERE file_id = :f::uuid) - :k").param("f", fileId).param("k", keep).update();
    }

    public Stats stats() {
        return db.sql("SELECT (SELECT count(*) FROM chunks) c, (SELECT coalesce(sum(size),0) FROM chunks) b, (SELECT count(*) FROM versions) v, (SELECT count(*) FROM files WHERE NOT deleted) f")
                .query((rs, i) -> new Stats(rs.getLong("c"), rs.getLong("b"), rs.getLong("v"), rs.getLong("f"))).single();
    }

    public long logicalBytes(String owner) { return db.sql("SELECT coalesce(sum(size),0) FROM files WHERE owner = :o AND NOT deleted").param("o", owner).query(Long.class).single(); }
}
