package com.jkbootup.scheduler.store;

import com.jkbootup.scheduler.core.Shards;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/** Which scheduler node owns which shard. All times are the database's own, so no node's clock can make a lease longer. */
@Repository
public class ShardStore {
    public record Lease(int shard, String owner, long epoch, long remainingMs) {}

    private final JdbcClient db;
    private final TransactionTemplate tx;

    public ShardStore(JdbcClient db, TransactionTemplate tx) { this.db = db; this.tx = tx; }

    /** Says "I am alive" and returns how many nodes are. */
    public int heartbeat(String node, Duration ttl) {
        db.sql("""
                INSERT INTO scheduler_node VALUES (:node, now() + :ttl * interval '1 ms')
                ON CONFLICT (node_id) DO UPDATE SET alive_until = excluded.alive_until""")
                .param("node", node).param("ttl", ttl.toMillis()).update();
        db.sql("DELETE FROM scheduler_node WHERE alive_until < now() - interval '1 minute'").update();
        return db.sql("SELECT count(*) FROM scheduler_node WHERE alive_until > now()").query(Integer.class).single();
    }

    /** Extends the leases this node still has. A lease that ran out but was not taken yet is extended too: nobody else acted in between. */
    public Map<Integer, Long> renew(String node, Duration ttl) {
        return epochs(db.sql("""
                UPDATE shard_lease SET lease_until = now() + :ttl * interval '1 ms' WHERE owner = :node RETURNING shard, epoch""")
                .param("node", node).param("ttl", ttl.toMillis()));
    }

    /** Takes up to {@code limit} shards whose lease has run out. SKIP LOCKED keeps two nodes from waiting for each other. */
    public Map<Integer, Long> acquire(String node, Duration ttl, int limit) {
        return epochs(db.sql("""
                UPDATE shard_lease SET owner = :node, epoch = epoch + 1, lease_until = now() + :ttl * interval '1 ms'
                WHERE shard IN (SELECT shard FROM shard_lease WHERE lease_until < now() ORDER BY shard LIMIT :limit FOR UPDATE SKIP LOCKED)
                RETURNING shard, epoch""")
                .param("node", node).param("ttl", ttl.toMillis()).param("limit", limit));
    }

    private static Map<Integer, Long> epochs(JdbcClient.StatementSpec sql) {
        Map<Integer, Long> m = new TreeMap<>();
        sql.query(rs -> { m.put(rs.getInt(1), rs.getLong(2)); });
        return m;
    }

    public void release(String node, List<Integer> shards) {
        db.sql("UPDATE shard_lease SET owner = NULL, lease_until = '-infinity' WHERE owner = :node AND shard = ANY(:shards)")
                .param("node", node).param("shards", shards.toArray(Integer[]::new)).update();
    }

    public void leave(String node) {
        tx.executeWithoutResult(t -> {
            db.sql("UPDATE shard_lease SET owner = NULL, lease_until = '-infinity' WHERE owner = :node").param("node", node).update();
            db.sql("DELETE FROM scheduler_node WHERE node_id = :node").param("node", node).update();
        });
    }

    public List<Lease> all() {
        return db.sql("""
                SELECT shard, owner, epoch, greatest(0, coalesce(extract(epoch FROM nullif(lease_until, '-infinity') - now()) * 1000, 0))::bigint
                FROM shard_lease ORDER BY shard LIMIT :n""").param("n", Shards.COUNT)
                .query((rs, i) -> new Lease(rs.getInt(1), rs.getString(2), rs.getLong(3), rs.getLong(4))).list();
    }

    public List<String> liveNodes() {
        return db.sql("SELECT node_id FROM scheduler_node WHERE alive_until > now() ORDER BY node_id").query(String.class).list();
    }
}
