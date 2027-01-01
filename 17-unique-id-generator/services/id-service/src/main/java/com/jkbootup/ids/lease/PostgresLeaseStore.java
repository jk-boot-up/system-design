package com.jkbootup.ids.lease;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

public class PostgresLeaseStore implements LeaseStore {
    /** clock_timestamp(), not now(): now() is the start of the transaction, which may have waited. */
    private static final String NOW = "(extract(epoch FROM clock_timestamp()) * 1000)::bigint";

    private final JdbcClient jdbc;

    public PostgresLeaseStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Lease> acquire(String owner, long leaseMs) {
        // SKIP LOCKED: a hundred nodes that start together each take a different row at once, instead of queueing for the same one.
        return jdbc.sql("""
                WITH t AS MATERIALIZED (SELECT %s AS now_ms),
                free AS (
                    SELECT l.worker_id FROM worker_lease l, t WHERE l.reserved_until <= t.now_ms
                    ORDER BY l.reserved_until, l.worker_id LIMIT 1 FOR UPDATE OF l SKIP LOCKED)
                UPDATE worker_lease w
                   SET epoch = w.epoch + 1, owner = :owner, reserved_until = t.now_ms + :lease, changed_at = clock_timestamp()
                  FROM free, t WHERE w.worker_id = free.worker_id
                RETURNING w.worker_id, new.epoch AS epoch, old.reserved_until AS from_ms, new.reserved_until AS until_ms, t.now_ms
                """.formatted(NOW))
                .param("owner", owner).param("lease", leaseMs)
                .query((r, i) -> new Lease(r.getInt("worker_id"), r.getLong("epoch"), r.getLong("from_ms"), r.getLong("until_ms"), r.getLong("now_ms")))
                .optional();
    }

    @Override
    public Optional<Renewal> renew(int worker, long epoch, long leaseMs) {
        // A window that has ended but was not taken by anybody is simply prolonged: the epoch proves that nobody used the number in between.
        return jdbc.sql("""
                UPDATE worker_lease SET reserved_until = greatest(reserved_until, %1$s + :lease), changed_at = clock_timestamp()
                 WHERE worker_id = :worker AND epoch = :epoch
                RETURNING reserved_until, %1$s AS now_ms
                """.formatted(NOW))
                .param("lease", leaseMs).param("worker", worker).param("epoch", epoch)
                .query((r, i) -> new Renewal(r.getLong("reserved_until"), r.getLong("now_ms"))).optional();
    }

    @Override
    public void release(int worker, long epoch, long lastUsedMs) {
        // The epoch grows here too, so a renewal of the same process that is still on its way finds nothing to renew.
        jdbc.sql("""
                UPDATE worker_lease SET reserved_until = least(reserved_until, :last + 1), epoch = epoch + 1, owner = NULL, changed_at = clock_timestamp()
                 WHERE worker_id = :worker AND epoch = :epoch
                """).param("last", lastUsedMs).param("worker", worker).param("epoch", epoch).update();
    }
}
