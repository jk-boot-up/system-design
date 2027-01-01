package com.jkbootup.objects.store;

import com.jkbootup.objects.ObjectsProperties.NodeSeed;
import com.jkbootup.objects.core.Lister;
import com.jkbootup.objects.core.Stripe;
import com.jkbootup.objects.nodes.ShardStore.ShardId;
import com.jkbootup.objects.service.ApiException;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * All metadata. The commit of an object is one transaction here, after its shards are safe on the nodes: before it nobody sees the object, after it
 * everybody does, whichever gateway they ask. That single point is where the consistency of the whole system comes from.
 */
@Repository
public class MetadataStore {
    public record Bucket(long id, String name, String owner, boolean versioning, Instant createdAt) {}
    public record Version(long id, String key, boolean latest, boolean deleteMarker, long size, String etag, String contentType, String userMetadata, Instant createdAt) {}
    public record Part(int number, UUID blob, long start, long size) {}
    public record UploadPart(int number, UUID blob, long size, String etag) {}
    public record Upload(UUID id, long bucketId, String key, String contentType, String state, Long versionId) {}
    public record NodeRow(int id, String url, String zone, double weight, String status, boolean draining, Instant lastSeen, long used, long capacity) {}
    public record RepairTask(UUID blob, int seq, int shard, String reason, int margin, int attempts) {}
    public record GcTask(UUID blob, int node) {}
    public record Event(String cursor, String type, String key, long versionId, long size, String etag, Instant at) {}
    /** What a PUT wants to become. {@code ifMatch}: replace only this ETag; {@code onlyNew}: only if there is no object yet. */
    public record Draft(String key, String contentType, String userMetadata, String ifMatch, boolean onlyNew, String idempotencyKey) {}
    public record Stored(UUID blob, long size, String etag, List<Stripe> stripes) {}

    private static final String VERSION = "id, key, latest, delete_marker, size, etag, content_type, user_metadata, created_at";

    private final JdbcClient db;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    MetadataStore(JdbcClient db, JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.db = db;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(manager);
    }

    // ---------- buckets ----------

    public Bucket createBucket(String name, String owner, boolean versioning) {
        try {
            db.sql("insert into bucket (name, owner, versioning) values (?, ?, ?)").params(name, owner, versioning).update();
        } catch (DuplicateKeyException e) {
            Bucket b = bucket(name).orElseThrow(ApiException::noSuchBucket);
            if (!b.owner.equals(owner)) throw new ApiException(409, "BucketAlreadyExists", "the name is taken");
            if (b.versioning != versioning) db.sql("update bucket set versioning = ? where id = ?").params(versioning, b.id).update();
        }
        return bucket(name).orElseThrow(ApiException::noSuchBucket);
    }

    public Optional<Bucket> bucket(String name) {
        return db.sql("select id, name, owner, versioning, created_at from bucket where name = ?").param(name).query(MetadataStore::mapBucket).optional();
    }

    public List<Bucket> buckets(String owner) {
        return db.sql("select id, name, owner, versioning, created_at from bucket where owner = ? order by name").param(owner).query(MetadataStore::mapBucket).list();
    }

    public void deleteBucket(long id) {
        tx.executeWithoutResult(s -> {
            // Waits for running commits, which hold a share lock on this row, and keeps new ones out.
            db.sql("select 1 from bucket where id = ? for update").param(id).query(Integer.class).optional().orElseThrow(ApiException::noSuchBucket);
            boolean used = db.sql("select exists (select 1 from object_version where bucket_id = ?) or exists (select 1 from multipart_upload where bucket_id = ? and state = 'OPEN')")
                    .params(id, id).query(Boolean.class).single();
            if (used) throw new ApiException(409, "BucketNotEmpty", "delete the objects, their versions and the open uploads first");
            db.sql("delete from multipart_upload where bucket_id = ?").param(id).update();
            db.sql("delete from bucket where id = ?").param(id).update();
        });
    }

    private static Bucket mapBucket(ResultSet r, int n) throws SQLException {
        return new Bucket(r.getLong(1), r.getString(2), r.getString(3), r.getBoolean(4), r.getTimestamp(5).toInstant());
    }

    // ---------- blobs ----------

    public void beginBlob(UUID id) { db.sql("insert into blob (id, state) values (?, 'PENDING')").param(id).update(); }

    /** The upload failed or lost its race: its bytes may go at once, nobody has ever seen them. */
    public void abandonBlob(UUID id) { db.sql("update blob set state = 'DELETED', delete_after = now() where id = ? and state = 'PENDING'").param(id).update(); }

    private void publish(Stored s) {
        int n = db.sql("update blob set state = 'LIVE', size = ? where id = ? and state = 'PENDING'").params(s.size, s.blob).update();
        if (n != 1) throw new ApiException(503, "SlowDown", "the upload took too long and was cleaned up; send it again");
        jdbc.batchUpdate("insert into stripe (blob_id, seq, k, m, data_len, shard_len, nodes, crcs) values (?, ?, ?, ?, ?, ?, ?, ?)", s.stripes, 200, (ps, t) -> {
            ps.setObject(1, t.blob());
            ps.setInt(2, t.seq());
            ps.setInt(3, t.k());
            ps.setInt(4, t.m());
            ps.setInt(5, t.dataLength());
            ps.setInt(6, t.shardLength());
            ps.setObject(7, t.nodes());
            ps.setObject(8, t.crcs());
        });
        for (Stripe t : s.stripes) for (int i = 0; i < t.nodes().length; i++) if (t.nodes()[i] == 0) addRepair(t.blob(), t.seq(), i, "NOT_WRITTEN", t.m() - t.missing());
    }

    private void retire(List<UUID> blobs, Duration grace) {
        for (UUID b : blobs) db.sql("update blob set state = 'DELETED', delete_after = now() + ? * interval '1 millisecond' where id = ? and state = 'LIVE'").params(grace.toMillis(), b).update();
    }

    // ---------- commit ----------

    public Version commit(Bucket bucket, Draft draft, Stored stored, Duration grace) {
        return tx.execute(s -> {
            boolean versioning = lockKey(bucket.id, draft.key);
            if (draft.idempotencyKey != null) {
                var before = db.sql("select " + VERSION + " from object_version where bucket_id = ? and key = ? and idempotency_key = ?")
                        .params(bucket.id, draft.key, draft.idempotencyKey).query(MetadataStore::mapVersion).optional();
                if (before.isPresent()) {
                    abandonBlob(stored.blob);
                    return before.get();
                }
            }
            publish(stored);
            return insertVersion(bucket.id, versioning, draft, stored.size, stored.etag, List.of(new Part(1, stored.blob, 0, stored.size)), grace);
        });
    }

    /** One writer per key at a time; writers of other keys are not held up. Returns the versioning flag, read under the lock on the bucket. */
    private boolean lockKey(long bucketId, String key) {
        boolean versioning = db.sql("select versioning from bucket where id = ? for key share").param(bucketId).query(Boolean.class).optional().orElseThrow(ApiException::noSuchBucket);
        db.sql("select pg_advisory_xact_lock(hashtextextended(?, 0))").param(bucketId + "/" + key).query((r, n) -> 1).single();
        return versioning;
    }

    private Version insertVersion(long bucketId, boolean versioning, Draft d, long size, String etag, List<Part> parts, Duration grace) {
        Optional<Version> current = latest(bucketId, d.key);
        String currentTag = current.filter(v -> !v.deleteMarker).map(Version::etag).orElse(null);
        if (d.onlyNew && currentTag != null) throw new ApiException(412, "PreconditionFailed", "the object exists already");
        if (d.ifMatch != null && !d.ifMatch.equals(currentTag)) throw new ApiException(412, "PreconditionFailed", "the object has another ETag now");
        replaceLatest(current, versioning, grace);
        long id = db.sql("""
                insert into object_version (bucket_id, key, latest, size, etag, content_type, user_metadata, idempotency_key) values (?, ?, true, ?, ?, ?, ?, ?) returning id""")
                .params(bucketId, d.key, size, etag, d.contentType, d.userMetadata, d.idempotencyKey).query(Long.class).single();
        jdbc.batchUpdate("insert into object_part (version_id, part_no, blob_id, start_at, size) values (?, ?, ?, ?, ?)", parts, 500, (ps, p) -> {
            ps.setLong(1, id);
            ps.setInt(2, p.number);
            ps.setObject(3, p.blob);
            ps.setLong(4, p.start);
            ps.setLong(5, p.size);
        });
        event(bucketId, "ObjectCreated", d.key, id, size, etag);
        return version(bucketId, d.key, id).orElseThrow();
    }

    private void replaceLatest(Optional<Version> current, boolean versioning, Duration grace) {
        if (current.isEmpty()) return;
        if (versioning) db.sql("update object_version set latest = false where id = ?").param(current.get().id).update();
        else dropVersion(current.get().id, grace);
    }

    private void dropVersion(long id, Duration grace) {
        List<UUID> blobs = db.sql("select blob_id from object_part where version_id = ?").param(id).query(UUID.class).list();
        db.sql("delete from object_version where id = ?").param(id).update();
        retire(blobs, grace);
    }

    /** Deletes the object, or with {@code versionId} one version for good. Deleting what is not there succeeds, so a repeated call is harmless. */
    public void delete(Bucket bucket, String key, Long versionId, Duration grace) {
        tx.executeWithoutResult(s -> {
            boolean versioning = lockKey(bucket.id, key);
            if (versionId != null) {
                Optional<Version> v = version(bucket.id, key, versionId);
                if (v.isEmpty()) return;
                dropVersion(versionId, grace);
                if (v.get().latest) db.sql("update object_version set latest = true where id = (select max(id) from object_version where bucket_id = ? and key = ?)").params(bucket.id, key).update();
                event(bucket.id, "VersionDeleted", key, versionId, v.get().size, v.get().etag);
                return;
            }
            Optional<Version> current = latest(bucket.id, key);
            if (current.isEmpty() || current.get().deleteMarker) return;
            replaceLatest(current, versioning, grace);
            long id = current.get().id;
            if (versioning) id = db.sql("insert into object_version (bucket_id, key, latest, delete_marker) values (?, ?, true, true) returning id").params(bucket.id, key).query(Long.class).single();
            event(bucket.id, "ObjectDeleted", key, id, 0, "");
        });
    }

    // ---------- read ----------

    public Optional<Version> latest(long bucketId, String key) {
        return db.sql("select " + VERSION + " from object_version where bucket_id = ? and key = ? and latest").params(bucketId, key).query(MetadataStore::mapVersion).optional();
    }

    public Optional<Version> version(long bucketId, String key, long id) {
        return db.sql("select " + VERSION + " from object_version where bucket_id = ? and key = ? and id = ?").params(bucketId, key, id).query(MetadataStore::mapVersion).optional();
    }

    public List<Version> history(long bucketId, String key) {
        return db.sql("select " + VERSION + " from object_version where bucket_id = ? and key = ? order by id desc limit 1000").params(bucketId, key).query(MetadataStore::mapVersion).list();
    }

    public List<Version> page(long bucketId, Lister.Range r) {
        String sql = "select " + VERSION + " from object_version where bucket_id = ? and latest and not delete_marker and key " + (r.inclusive() ? ">=" : ">") + " ?"
                + (r.before() == null ? "" : " and key < ?") + " order by key limit ?";
        var q = db.sql(sql).param(bucketId).param(r.from());
        if (r.before() != null) q = q.param(r.before());
        return q.param(r.limit()).query(MetadataStore::mapVersion).list();
    }

    public List<Part> parts(long versionId) {
        return db.sql("select part_no, blob_id, start_at, size from object_part where version_id = ? order by part_no").param(versionId)
                .query((r, n) -> new Part(r.getInt(1), r.getObject(2, UUID.class), r.getLong(3), r.getLong(4))).list();
    }

    public List<Stripe> stripes(UUID blob, int from, int to) {
        return db.sql("select blob_id, seq, k, m, data_len, shard_len, nodes, crcs from stripe where blob_id = ? and seq between ? and ? order by seq").params(blob, from, to)
                .query(MetadataStore::mapStripe).list();
    }

    private static Version mapVersion(ResultSet r, int n) throws SQLException {
        return new Version(r.getLong(1), r.getString(2), r.getBoolean(3), r.getBoolean(4), r.getLong(5), r.getString(6), r.getString(7), r.getString(8), r.getTimestamp(9).toInstant());
    }

    private static Stripe mapStripe(ResultSet r, int n) throws SQLException {
        return new Stripe(r.getObject(1, UUID.class), r.getInt(2), r.getInt(3), r.getInt(4), r.getInt(5), r.getInt(6), ints(r.getArray(7)), ints(r.getArray(8)));
    }

    private static int[] ints(Array a) throws SQLException {
        Integer[] v = (Integer[]) a.getArray();
        int[] out = new int[v.length];
        for (int i = 0; i < v.length; i++) out[i] = v[i];
        return out;
    }

    // ---------- multipart ----------

    public UUID createUpload(Bucket b, String key, String contentType) {
        UUID id = UUID.randomUUID();
        db.sql("insert into multipart_upload (id, bucket_id, key, content_type) values (?, ?, ?, ?)").params(id, b.id, key, contentType).update();
        return id;
    }

    public Optional<Upload> upload(UUID id, boolean lock) {
        return db.sql("select id, bucket_id, key, content_type, state, version_id from multipart_upload where id = ?" + (lock ? " for update" : "")).param(id)
                .query((r, n) -> new Upload(r.getObject(1, UUID.class), r.getLong(2), r.getString(3), r.getString(4), r.getString(5), (Long) r.getObject(6))).optional();
    }

    /** A part sent twice replaces itself. */
    public void savePart(UUID upload, int number, Stored stored) {
        tx.executeWithoutResult(s -> {
            Upload u = upload(upload, true).filter(x -> x.state.equals("OPEN")).orElseThrow(ApiException::noSuchUpload);
            List<UUID> old = db.sql("delete from multipart_part where upload_id = ? and part_no = ? returning blob_id").params(u.id, number).query(UUID.class).list();
            retire(old, Duration.ZERO);
            publish(stored);
            db.sql("insert into multipart_part (upload_id, part_no, blob_id, size, etag) values (?, ?, ?, ?, ?)").params(u.id, number, stored.blob, stored.size, stored.etag).update();
        });
    }

    public List<UploadPart> uploadParts(UUID upload) {
        return db.sql("select part_no, blob_id, size, etag from multipart_part where upload_id = ? order by part_no").param(upload)
                .query((r, n) -> new UploadPart(r.getInt(1), r.getObject(2, UUID.class), r.getLong(3), r.getString(4))).list();
    }

    public interface PartsCheck { String etagOf(List<UploadPart> chosen); }

    /**
     * Makes one object of the parts by writing rows; no byte of the data moves, so completing 5 GB takes as long as completing 5 MB. Asking again after a lost
     * answer returns the object that was made before.
     */
    public Version complete(Bucket bucket, UUID upload, List<Integer> numbers, PartsCheck check, Duration grace) {
        return tx.execute(s -> {
            Upload u = upload(upload, true).filter(x -> x.bucketId == bucket.id && !x.state.equals("ABORTED")).orElseThrow(ApiException::noSuchUpload);
            if (u.state.equals("COMPLETED")) return version(u.bucketId, u.key, u.versionId).orElseThrow(ApiException::noSuchUpload);
            List<UploadPart> have = uploadParts(upload), chosen = new ArrayList<>();
            for (int n : numbers) chosen.add(have.stream().filter(p -> p.number == n).findFirst().orElseThrow(() -> new ApiException(400, "InvalidPart", "part " + n + " was not uploaded")));
            String etag = check.etagOf(chosen);
            boolean versioning = lockKey(u.bucketId, u.key);
            List<Part> parts = new ArrayList<>();
            long at = 0;
            for (UploadPart p : chosen) { parts.add(new Part(p.number, p.blob, at, p.size)); at += p.size; }
            Version v = insertVersion(u.bucketId, versioning, new Draft(u.key, u.contentType, "", null, false, null), at, etag, parts, grace);
            retire(have.stream().filter(p -> !chosen.contains(p)).map(UploadPart::blob).toList(), Duration.ZERO);
            db.sql("delete from multipart_part where upload_id = ?").param(upload).update();
            db.sql("update multipart_upload set state = 'COMPLETED', version_id = ? where id = ?").params(v.id, upload).update();
            return v;
        });
    }

    public void abort(UUID upload) {
        tx.executeWithoutResult(s -> {
            Upload u = upload(upload, true).orElseThrow(ApiException::noSuchUpload);
            if (u.state.equals("COMPLETED")) throw ApiException.noSuchUpload();
            retire(db.sql("delete from multipart_part where upload_id = ? returning blob_id").param(upload).query(UUID.class).list(), Duration.ZERO);
            db.sql("update multipart_upload set state = 'ABORTED' where id = ?").param(upload).update();
        });
    }

    public List<UUID> staleUploads(Duration age) {
        return db.sql("select id from multipart_upload where state = 'OPEN' and created_at < now() - ? * interval '1 millisecond' limit 100").param(age.toMillis()).query(UUID.class).list();
    }

    // ---------- events ----------

    private void event(long bucketId, String type, String key, long version, long size, String etag) {
        db.sql("insert into bucket_event (bucket_id, type, key, version_id, size, etag) values (?, ?, ?, ?, ?, ?)").params(bucketId, type, key, version, size, etag).update();
    }

    /**
     * Events after a cursor. Only transactions older than every running one are shown. An event with a smaller position can therefore not appear later, which
     * would make a reader miss it.
     */
    public List<Event> events(long bucketId, String cursor, int limit) {
        long tx = 0, id = 0;
        if (cursor != null && !cursor.isEmpty()) {
            try {
                String[] p = cursor.split("\\.", 2);
                tx = Long.parseLong(p[0]);
                id = Long.parseLong(p[1]);
            } catch (RuntimeException e) { throw new ApiException(400, "InvalidArgument", "the cursor cannot be read"); }
        }
        return db.sql("""
                select tx::text::bigint, id, type, key, version_id, size, etag, created_at from bucket_event
                where bucket_id = ? and tx < pg_snapshot_xmin(pg_current_snapshot()) and (tx, id) > (?::text::xid8, ?) order by tx, id limit ?""")
                .params(bucketId, Long.toString(tx), id, limit)
                .query((r, n) -> new Event(r.getLong(1) + "." + r.getLong(2), r.getString(3), r.getString(4), r.getLong(5), r.getLong(6), r.getString(7), r.getTimestamp(8).toInstant())).list();
    }

    // ---------- nodes ----------

    public void seedNodes(List<NodeSeed> seeds) {
        for (NodeSeed s : seeds) db.sql("insert into storage_node (id, url, zone) values (?, ?, ?) on conflict (id) do update set url = excluded.url, zone = excluded.zone").params(s.id(), s.url(), s.zone()).update();
    }

    public List<NodeRow> nodes() {
        return db.sql("select id, url, zone, weight, status, draining, last_seen, used, capacity from storage_node order by id")
                .query((r, n) -> new NodeRow(r.getInt(1), r.getString(2), r.getString(3), r.getDouble(4), r.getString(5), r.getBoolean(6), r.getTimestamp(7).toInstant(), r.getLong(8), r.getLong(9))).list();
    }

    /** Any gateway that reaches the node keeps it alive; so one gateway with a broken network cannot declare nodes dead. */
    public void seen(int node, long used, long capacity) {
        db.sql("update storage_node set last_seen = now(), status = 'UP', used = ?, capacity = ? where id = ?").params(used, capacity, node).update();
    }

    public int markDown(Duration after) {
        return db.sql("update storage_node set status = 'DOWN' where status = 'UP' and last_seen < now() - ? * interval '1 millisecond'").param(after.toMillis()).update();
    }

    /**
     * Gives up on nodes that stayed silent, unless more than {@code brake} are silent at once: that many at the same time is a broken network and not broken
     * disks, and copying their data around would make it worse.
     */
    public List<Integer> markLost(Duration after, int brake) {
        return db.sql("""
                update storage_node set status = 'LOST' where status = 'DOWN' and last_seen < now() - ? * interval '1 millisecond'
                and (select count(*) from storage_node where status <> 'UP') <= ? returning id""").params(after.toMillis(), brake).query(Integer.class).list();
    }

    public boolean drain(int node, boolean on) { return db.sql("update storage_node set draining = ? where id = ?").params(on, node).update() == 1; }

    // ---------- repair ----------

    public void addRepair(UUID blob, int seq, int shard, String reason, int margin) {
        db.sql("""
                insert into repair_task (blob_id, seq, shard, reason, margin) select ?, ?, ?, ?, ? where exists (select 1 from stripe where blob_id = ? and seq = ?)
                on conflict (blob_id, seq, shard) do update set margin = least(repair_task.margin, excluded.margin)""").params(blob, seq, shard, reason, margin, blob, seq).update();
    }

    /** One task for every shard on the node. The margin counts the shards of the stripe on all nodes that are not up, so the weakest stripes go first. */
    public int addRepairsForNode(int node, String reason) {
        return tx.execute(s -> {
            int added = db.sql("""
                    insert into repair_task (blob_id, seq, shard, reason, margin)
                    select s.blob_id, s.seq, p.i - 1, ?, s.m - (select count(*) from unnest(s.nodes) x(id) left join storage_node n on n.id = x.id where n.id is null or n.status <> 'UP')
                    from stripe s cross join lateral unnest(s.nodes) with ordinality p(id, i) where s.nodes @> array[?] and p.id = ?
                    on conflict (blob_id, seq, shard) do nothing""").params(reason, node, node).update();
            db.sql("""
                    update repair_task t set margin = x.margin from (select blob_id, seq, min(margin) as margin from repair_task group by blob_id, seq) x
                    where t.blob_id = x.blob_id and t.seq = x.seq and t.margin > x.margin""").update();
            return added;
        });
    }

    /** Takes tasks for a while. If this gateway dies, they become free again; if another one asks at the same time, it gets others. */
    public List<RepairTask> claimRepairs(int limit, Duration lease) {
        return db.sql("""
                update repair_task t set not_before = now() + ? * interval '1 millisecond', attempts = attempts + 1
                from (select blob_id, seq, shard from repair_task where not_before <= now() order by margin, created_at limit ? for update skip locked) c
                where t.blob_id = c.blob_id and t.seq = c.seq and t.shard = c.shard returning t.blob_id, t.seq, t.shard, t.reason, t.margin, t.attempts""")
                .params(lease.toMillis(), limit).query((r, n) -> new RepairTask(r.getObject(1, UUID.class), r.getInt(2), r.getInt(3), r.getString(4), r.getInt(5), r.getInt(6))).list();
    }

    public void dropRepair(RepairTask t) { db.sql("delete from repair_task where blob_id = ? and seq = ? and shard = ?").params(t.blob, t.seq, t.shard).update(); }

    public void postponeRepair(RepairTask t, Duration wait) {
        db.sql("update repair_task set not_before = now() + ? * interval '1 millisecond' where blob_id = ? and seq = ? and shard = ?").params(wait.toMillis(), t.blob, t.seq, t.shard).update();
    }

    /** Points the stripe to the new home of the shard and ends the task, both or neither. False: the blob was deleted or somebody else was faster. */
    public boolean finishRepair(RepairTask t, int oldNode, int newNode) {
        return Boolean.TRUE.equals(tx.execute(s -> {
            boolean live = db.sql("select state = 'LIVE' from blob where id = ? for share").param(t.blob).query(Boolean.class).optional().orElse(false);
            int n = !live ? 0 : db.sql("update stripe set nodes[?] = ? where blob_id = ? and seq = ? and nodes[?] = ?").params(t.shard + 1, newNode, t.blob, t.seq, t.shard + 1, oldNode).update();
            dropRepair(t);
            return n == 1;
        }));
    }

    public record RepairSummary(long waiting, long mostUrgentMargin) {}

    public RepairSummary repairs() {
        return db.sql("select count(*), coalesce(min(margin), 99) from repair_task").query((r, n) -> new RepairSummary(r.getLong(1), r.getLong(2))).single();
    }

    // ---------- cleaning ----------

    /** Turns blobs that nobody needs into one delete per node, and forgets the blobs. */
    public int sweepBlobs(Duration pendingTtl, int limit) {
        return tx.execute(s -> {
            List<UUID> ids = db.sql("""
                    select id from blob where (state = 'DELETED' and delete_after <= now()) or (state = 'PENDING' and created_at < now() - ? * interval '1 millisecond')
                    limit ? for update skip locked""").params(pendingTtl.toMillis(), limit).query(UUID.class).list();
            for (UUID id : ids) {
                // Without stripes the upload never finished, and only the nodes know which of them got something: ask all.
                int known = db.sql("insert into gc_task (blob_id, node_id) select distinct ?::uuid, x.id from stripe s cross join lateral unnest(s.nodes) x(id) where s.blob_id = ? and x.id > 0 on conflict do nothing")
                        .params(id, id).update();
                if (known == 0) db.sql("insert into gc_task (blob_id, node_id) select ?::uuid, id from storage_node on conflict do nothing").param(id).update();
                db.sql("delete from blob where id = ?").param(id).update();
            }
            return ids.size();
        });
    }

    public List<GcTask> claimGc(int limit, Duration lease) {
        return db.sql("""
                update gc_task t set not_before = now() + ? * interval '1 millisecond' from
                (select g.blob_id, g.node_id from gc_task g join storage_node n on n.id = g.node_id where g.not_before <= now() and n.status = 'UP' limit ? for update of g skip locked) c
                where t.blob_id = c.blob_id and t.node_id = c.node_id returning t.blob_id, t.node_id""").params(lease.toMillis(), limit)
                .query((r, n) -> new GcTask(r.getObject(1, UUID.class), r.getInt(2))).list();
    }

    public void finishGc(GcTask t) { db.sql("delete from gc_task where blob_id = ? and node_id = ?").params(t.blob, t.node).update(); }

    public long gcWaiting() { return db.sql("select count(*) from gc_task").query(Long.class).single(); }

    // ---------- audit ----------

    /** Live stripes after a position, for the walk that asks the nodes whether they still have everything. */
    public List<Stripe> stripesAfter(UUID blob, int seq, int limit) {
        return db.sql("""
                select s.blob_id, s.seq, s.k, s.m, s.data_len, s.shard_len, s.nodes, s.crcs from stripe s join blob b on b.id = s.blob_id
                where b.state = 'LIVE' and (s.blob_id, s.seq) > (?, ?) order by s.blob_id, s.seq limit ?""").params(blob, seq, limit).query(MetadataStore::mapStripe).list();
    }

    /**
     * Which of these shards, all found on {@code node}, have no reason to be there? A running upload and a waiting repair are reasons. The caller lists the
     * node first and asks here second: a shard that was written in between is then either still in progress or already in its stripe.
     */
    public List<ShardId> unwanted(int node, List<ShardId> found) {
        return db.sql("""
                select x.b, x.s, x.i from unnest(?::uuid[], ?::int[], ?::int[]) x(b, s, i)
                where not exists (select 1 from blob where id = x.b and state = 'PENDING')
                  and not exists (select 1 from stripe t where t.blob_id = x.b and t.seq = x.s and t.nodes[x.i + 1] = ?)
                  and not exists (select 1 from repair_task r where r.blob_id = x.b and r.seq = x.s and r.shard = x.i)""")
                .params(found.stream().map(f -> f.blob().toString()).toArray(String[]::new), found.stream().mapToInt(ShardId::stripe).toArray(), found.stream().mapToInt(ShardId::index).toArray(), node)
                .query((r, n) -> new ShardId(r.getObject(1, UUID.class), r.getInt(2), r.getInt(3))).list();
    }

    /** True for one caller at a time, and for the others again after {@code life}: a job that needs to run once, not once per gateway. */
    public boolean claimJob(String name, Duration life) {
        return db.sql("""
                insert into job_lease (name, until) values (?, now() + ? * interval '1 millisecond')
                on conflict (name) do update set until = excluded.until where job_lease.until < now()""").params(name, life.toMillis()).update() == 1;
    }

    /** Events and closed uploads are kept for a while and then dropped. */
    public void trim(Duration age) {
        db.sql("delete from bucket_event where created_at < now() - ? * interval '1 millisecond'").param(age.toMillis()).update();
        db.sql("delete from multipart_upload where state <> 'OPEN' and created_at < now() - ? * interval '1 millisecond'").param(age.toMillis()).update();
    }
}
