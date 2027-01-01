package com.jkbootup.scheduler.store;

import com.jkbootup.scheduler.core.AttemptEnd;
import com.jkbootup.scheduler.core.Backoff;
import com.jkbootup.scheduler.core.TaskState;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The queue as workers see it: claim, heartbeat, end.
 *
 * <p>Lock order is always run first, then task. Claiming and heartbeats lock only tasks and never wait for a run, so no cycle can form.
 */
@Repository
public class TaskStore {
    public record Claimed(UUID taskId, UUID runId, String jobName, String taskKey, String handler, String payload, int attempt, int maxAttempts,
                          long fencingToken, int timeoutMs, Instant scheduledFor) {}
    public record Held(UUID taskId, long fencingToken) {}
    public enum EndResult { APPLIED, REPEATED, LEASE_LOST, UNKNOWN_TASK }

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final RandomGenerator random;

    public TaskStore(JdbcTemplate db, TransactionTemplate tx, RandomGenerator random) { this.db = db; this.tx = tx; this.random = random; }

    /**
     * Gives out ready tasks. SKIP LOCKED lets many workers claim side by side without waiting and without getting the same row. Every claim draws a new
     * fencing token, larger than all before it.
     */
    public List<Claimed> claim(String worker, Collection<String> handlers, int max, Duration lease) {
        return db.query("""
                WITH picked AS (
                  SELECT id FROM task_run WHERE state = 'READY' AND available_at <= clock_timestamp() AND handler = ANY(?)
                  ORDER BY priority, available_at LIMIT ? FOR UPDATE SKIP LOCKED)
                UPDATE task_run t SET state = 'RUNNING', attempt = attempt + 1, fencing_token = nextval('fencing_token'), worker_id = ?,
                  lease_until = clock_timestamp() + least(?, timeout_ms + 2000) * interval '1 ms', started_at = clock_timestamp(), last_error = NULL
                FROM picked p, job_run r WHERE t.id = p.id AND r.id = t.run_id
                RETURNING t.id, t.run_id, t.job_name, t.task_key, t.handler, t.payload, t.attempt, t.max_attempts, t.fencing_token, t.timeout_ms, r.scheduled_for""",
                (rs, i) -> new Claimed(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getInt(7), rs.getInt(8), rs.getLong(9), rs.getInt(10), rs.getTimestamp(11).toInstant()),
                handlers.toArray(String[]::new), max, worker, lease.toMillis());
    }

    /** Is there anything a worker could claim right now? One node asks once for all workers that wait on it. */
    public boolean anyReady() {
        return Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM task_run WHERE state = 'READY' AND available_at <= clock_timestamp())", Boolean.class));
    }

    /**
     * Extends leases and returns the tasks that are still held with that token; the worker must stop all others. A lease is never extended past the task's
     * own time limit, so a task that hangs while its worker is healthy still ends. The two extra seconds let the worker report the time-out itself.
     */
    public Set<UUID> heartbeat(List<Held> held, Duration lease) {
        return new HashSet<>(db.queryForList("""
                UPDATE task_run t SET lease_until = least(clock_timestamp() + ? * interval '1 ms', started_at + (timeout_ms + 2000) * interval '1 ms')
                FROM unnest(?::uuid[], ?::bigint[]) AS h(id, token)
                WHERE t.id = h.id AND t.fencing_token = h.token AND t.state = 'RUNNING' AND clock_timestamp() < started_at + (timeout_ms + 2000) * interval '1 ms'
                RETURNING t.id""", UUID.class, lease.toMillis(),
                held.stream().map(Held::taskId).toArray(UUID[]::new), held.stream().map(Held::fencingToken).toArray(Long[]::new)));
    }

    private record Row(UUID runId, String key, String state, int attempt, int maxAttempts, Backoff backoff, Long token, String worker, Timestamp startedAt, boolean expired) {}

    /** The end of an attempt, reported by a worker (with its token) or found by the reaper. Reporting the same end twice is harmless. */
    public EndResult end(UUID taskId, long token, AttemptEnd end, String error) {
        return tx.execute(t -> {
            List<UUID> run = db.queryForList("SELECT run_id FROM task_run WHERE id = ?", UUID.class, taskId);
            if (run.isEmpty()) return EndResult.UNKNOWN_TASK;
            db.query("SELECT 1 FROM job_run WHERE id = ? FOR UPDATE", rs -> { }, run.getFirst());
            Row k = db.query("SELECT *, lease_until < clock_timestamp() AS expired FROM task_run WHERE id = ? FOR UPDATE", (rs, i) -> new Row(rs.getObject("run_id", UUID.class),
                    rs.getString("task_key"), rs.getString("state"), rs.getInt("attempt"), rs.getInt("max_attempts"),
                    new Backoff(Duration.ofMillis(rs.getInt("backoff_base_ms")), Duration.ofMillis(rs.getInt("backoff_cap_ms"))),
                    rs.getObject("fencing_token", Long.class), rs.getString("worker_id"), rs.getTimestamp("started_at"), rs.getBoolean("expired")), taskId).stream().findFirst().orElse(null);
            if (k == null) return EndResult.UNKNOWN_TASK;
            if (!k.state().equals("RUNNING") || k.token() != token) {
                boolean same = !db.queryForList("SELECT 1 FROM task_attempt WHERE task_run_id = ? AND fencing_token = ? AND outcome = ?", Integer.class,
                        taskId, token, end.name()).isEmpty();
                return same ? EndResult.REPEATED : EndResult.LEASE_LOST;
            }
            if (end == AttemptEnd.LEASE_EXPIRED && !k.expired()) return EndResult.LEASE_LOST;       // a heartbeat came between the reaper's look and its lock

            AttemptEnd.Next n = end.apply(k.attempt(), k.maxAttempts(), k.backoff(), random);
            db.update("INSERT INTO task_attempt VALUES (?, ?, ?, ?, ?, clock_timestamp(), ?, ?)", taskId, token, k.attempt(), k.worker(), k.startedAt(), end.name(), error);
            db.update("""
                    UPDATE task_run SET state = ?, attempt = ?, available_at = clock_timestamp() + ? * interval '1 ms', lease_until = NULL, last_error = ?,
                      finished_at = CASE WHEN ? THEN clock_timestamp() END WHERE id = ?""",
                    n.state().name(), n.attempts(), n.delay().toMillis(), error, n.state().terminal(), taskId);
            if (n.state() == TaskState.SUCCEEDED) unblock(k.runId(), k.key());
            if (n.state() == TaskState.FAILED) failDependents(k.runId(), k.key());
            if (n.state().terminal()) finishIfComplete(k.runId());
            return EndResult.APPLIED;
        });
    }

    /** The run row is locked, so two parents that finish together count down one after the other and exactly one of them brings the counter to zero. */
    private void unblock(UUID run, String key) {
        int ready = db.queryForList("""
                UPDATE task_run SET waiting_on = waiting_on - 1, state = CASE WHEN waiting_on = 1 THEN 'READY' ELSE state END,
                  available_at = clock_timestamp()
                WHERE run_id = ? AND state = 'BLOCKED' AND ? = ANY(depends_on) RETURNING state""", String.class, run, key).size();
        if (ready > 0) db.query("SELECT pg_notify(?, '')", rs -> { }, FireStore.TASK_READY);
    }

    private void failDependents(UUID run, String key) {
        Set<String> down = FireStore.dag(dependencies(run)).descendants(key);
        if (!down.isEmpty())
            db.update("""
                    UPDATE task_run SET state = 'UPSTREAM_FAILED', finished_at = clock_timestamp(), last_error = 'task ' || ? || ' failed'
                    WHERE run_id = ? AND task_key = ANY(?) AND state = 'BLOCKED'""", key, run, down.toArray(String[]::new));
    }

    private Map<String, List<String>> dependencies(UUID run) {
        Map<String, List<String>> m = new LinkedHashMap<>();
        db.query("SELECT task_key, depends_on FROM task_run WHERE run_id = ?", rs -> { m.put(rs.getString(1), JobStore.strings(rs, "depends_on")); }, run);
        return m;
    }

    private void finishIfComplete(UUID run) {
        db.update("""
                UPDATE job_run r SET finished_at = clock_timestamp(), state = CASE WHEN s.failed THEN 'FAILED' ELSE 'SUCCEEDED' END
                FROM (SELECT bool_or(state NOT IN ('SUCCEEDED')) AS failed, bool_or(state IN ('BLOCKED','READY','RUNNING')) AS open FROM task_run WHERE run_id = ?) s
                WHERE r.id = ? AND r.state = 'ACTIVE' AND NOT s.open""", run, run);
    }

    /** Finds attempts whose worker stopped talking and ends them like any other attempt. Any node may do this; the row lock sorts out ties. */
    public int reap(int limit) {
        List<Held> dead = db.query("SELECT id, fencing_token FROM task_run WHERE state = 'RUNNING' AND lease_until < clock_timestamp() LIMIT ?",
                (rs, i) -> new Held(rs.getObject(1, UUID.class), rs.getLong(2)), limit);
        int n = 0;
        for (Held h : dead) if (end(h.taskId(), h.fencingToken(), AttemptEnd.LEASE_EXPIRED, "the worker stopped sending heartbeats, or the time limit passed") == EndResult.APPLIED) n++;
        return n;
    }

    /** Running tasks are cancelled at once in the books; their workers hear it with the next heartbeat and stop. */
    public boolean cancel(UUID run) {
        return Boolean.TRUE.equals(tx.execute(t -> {
            if (db.queryForList("SELECT id FROM job_run WHERE id = ? AND state = 'ACTIVE' FOR UPDATE", UUID.class, run).isEmpty()) return false;
            db.update("""
                    UPDATE task_run SET state = 'CANCELLED', finished_at = clock_timestamp(), lease_until = NULL
                    WHERE run_id = ? AND state IN ('BLOCKED','READY','RUNNING')""", run);
            db.update("UPDATE job_run SET state = 'CANCELLED', finished_at = clock_timestamp() WHERE id = ?", run);
            return true;
        }));
    }

    /** Starts a failed run again from where it broke: what succeeded stays, what failed gets a new set of attempts. */
    public boolean retry(UUID run) {
        return Boolean.TRUE.equals(tx.execute(t -> {
            if (db.queryForList("SELECT id FROM job_run WHERE id = ? AND state = 'FAILED' FOR UPDATE", UUID.class, run).isEmpty()) return false;
            db.update("""
                    UPDATE task_run t SET attempt = 0, finished_at = NULL, available_at = clock_timestamp(), waiting_on = w.n,
                      state = CASE WHEN w.n = 0 THEN 'READY' ELSE 'BLOCKED' END
                    FROM (SELECT c.id, (SELECT count(*) FROM task_run p WHERE p.run_id = c.run_id AND p.task_key = ANY(c.depends_on) AND p.state <> 'SUCCEEDED') AS n
                          FROM task_run c WHERE c.run_id = ? AND c.state IN ('FAILED','UPSTREAM_FAILED')) w
                    WHERE t.id = w.id""", run);
            db.update("UPDATE job_run SET state = 'ACTIVE', finished_at = NULL WHERE id = ?", run);
            db.query("SELECT pg_notify(?, '')", rs -> { }, FireStore.TASK_READY);
            return true;
        }));
    }

    /** Deletes old history in small pieces, so that no transaction is long and vacuum can keep up. */
    public int deleteFinishedBefore(Duration age, int limit) {
        return db.update("DELETE FROM job_run WHERE id IN (SELECT id FROM job_run WHERE finished_at < now() - ? * interval '1 second' LIMIT ?)", age.toSeconds(), limit);
    }

    public record Depth(long ready, long delayed, long running, long activeRuns) {}

    public Depth depth() {
        return db.queryForObject("""
                SELECT count(*) FILTER (WHERE state = 'READY' AND available_at <= clock_timestamp()), count(*) FILTER (WHERE state = 'READY' AND available_at > clock_timestamp()),
                  (SELECT count(*) FROM task_run WHERE state = 'RUNNING'), (SELECT count(*) FROM job_run WHERE state = 'ACTIVE')
                FROM task_run WHERE state = 'READY'""", (rs, i) -> new Depth(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)));
    }
}
