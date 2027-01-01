package com.jkbootup.scheduler.store;

import com.jkbootup.scheduler.core.Dag;
import com.jkbootup.scheduler.core.MisfirePlanner;
import com.jkbootup.scheduler.core.Shards;
import com.jkbootup.scheduler.core.Uuid7;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Firing: "this job is due" becomes a run with tasks, and the job moves on to its next time, in one transaction.
 *
 * <p>Three guards stand behind each other. The shard lease is checked inside the transaction and locked against a change of owner. The job row must still
 * be due. And a run is unique per job and fire time. Any one of them stops a double run; the lease alone would not, because a node can be frozen between
 * checking its lease and writing.
 */
@Repository
public class FireStore {
    /** The node's idea of database time can be a little ahead. Without this allowance such a job would be sent back and fire late. */
    static final Duration AHEAD = Duration.ofMillis(50);
    /** Tells waiting workers that there may be work. Only a hint; the probe in ReadySignal is the guarantee. */
    public static final String TASK_READY = "task_ready";

    public record Upcoming(UUID jobId, int shard, Instant fireAt) {}
    /** @param next for each job that was looked at: when to look again; empty means the schedule is finished or paused. */
    public record Result(int runs, int skipped, List<Long> lagMillis, Map<UUID, Optional<Instant>> next, Set<Integer> lostShards) {}

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final RandomGenerator random;

    public FireStore(JdbcTemplate db, TransactionTemplate tx, RandomGenerator random) { this.db = db; this.tx = tx; this.random = random; }

    /** Jobs of these shards with a fire time in (from, to], soonest first. */
    public List<Upcoming> upcoming(Collection<Integer> shards, Instant from, Instant to, int limit) {
        return db.query("""
                SELECT id, shard, next_fire_at FROM job
                WHERE state = 'ACTIVE' AND shard = ANY(?) AND next_fire_at > ? AND next_fire_at <= ? ORDER BY next_fire_at LIMIT ?""",
                (rs, i) -> new Upcoming(rs.getObject(1, UUID.class), rs.getInt(2), JobStore.instant(rs, "next_fire_at")),
                shards.toArray(Integer[]::new), JobStore.utc(from), JobStore.utc(to), limit);
    }

    public Optional<Upcoming> upcoming(UUID job) {
        return db.query("SELECT id, shard, next_fire_at FROM job WHERE id = ? AND state = 'ACTIVE' AND next_fire_at IS NOT NULL",
                (rs, i) -> new Upcoming(rs.getObject(1, UUID.class), rs.getInt(2), JobStore.instant(rs, "next_fire_at")), job).stream().findFirst();
    }

    private record NewRun(UUID id, JobStore.Job job, String key, Instant at, String state, String reason) {}

    public Result fire(String node, Map<Integer, Long> epochs, Collection<UUID> jobIds) {
        return tx.execute(t -> {
            // Guard one. FOR SHARE makes a node that wants to take over wait until this transaction has ended.
            Set<Integer> mine = new HashSet<>();
            db.query("SELECT shard, epoch FROM shard_lease WHERE owner = ? AND lease_until > now() ORDER BY shard FOR SHARE",
                    rs -> { if (Long.valueOf(rs.getLong(2)).equals(epochs.get(rs.getInt(1)))) mine.add(rs.getInt(1)); }, node);
            Instant now = db.queryForObject("SELECT clock_timestamp()", java.sql.Timestamp.class).toInstant().plus(AHEAD);

            // Guard two: the row as it is now, not as it was when the timer was set. Sorted, so two transactions cannot deadlock.
            List<JobStore.Job> jobs = db.query("SELECT * FROM job WHERE id = ANY(?) ORDER BY id FOR UPDATE", (rs, i) -> JobStore.job(rs),
                    (Object) jobIds.toArray(UUID[]::new));
            Map<UUID, Optional<Instant>> next = new HashMap<>();
            jobIds.forEach(id -> next.put(id, Optional.empty()));     // deleted jobs stay empty
            Set<Integer> lost = new HashSet<>();
            List<JobStore.Job> due = new ArrayList<>();
            for (JobStore.Job j : jobs) {
                if (!mine.contains(j.shard())) { lost.add(j.shard()); continue; }
                if (!j.state().equals("ACTIVE") || j.nextFireAt() == null) continue;
                if (j.nextFireAt().isAfter(now)) next.put(j.id(), Optional.of(j.nextFireAt()));
                else due.add(j);
            }
            if (due.isEmpty()) return new Result(0, 0, List.of(), next, lost);

            UUID[] ids = due.stream().map(JobStore.Job::id).toArray(UUID[]::new);
            Set<UUID> busy = new HashSet<>(db.queryForList("SELECT DISTINCT job_id FROM job_run WHERE job_id = ANY(?) AND state = 'ACTIVE'", UUID.class, (Object) ids));
            List<NewRun> runs = new ArrayList<>();
            List<Object[]> moves = new ArrayList<>();
            List<Long> lag = new ArrayList<>();
            for (JobStore.Job j : due) {
                JobSpec s = j.spec();
                MisfirePlanner.Plan p = MisfirePlanner.plan(s.schedule(), j.nextFireAt(), now, s.misfirePolicy(), Duration.ofMillis(s.misfireGraceMs()), s.maxCatchUp());
                if (p.dropped() > 0) runs.add(run(j, p.lastDropped(), "SKIPPED", "missed " + p.dropped() + " fire time(s), policy " + s.misfirePolicy()));
                for (Instant at : p.fires()) {
                    if (!s.allowOverlap() && !busy.add(j.id())) { runs.add(run(j, at, "SKIPPED", "the run before is still active")); continue; }
                    runs.add(run(j, at, "ACTIVE", null));
                    lag.add(Duration.between(at, now.minus(AHEAD)).toMillis());
                }
                next.put(j.id(), p.next());
                moves.add(new Object[] {JobStore.utc(p.next().orElse(null)), p.next().isEmpty() ? "DONE" : "ACTIVE", j.id()});
            }
            Set<UUID> inserted = insertRuns(runs);
            insertTasks(runs.stream().filter(r -> r.state().equals("ACTIVE") && inserted.contains(r.id())).toList(), tasksOf(ids), now.minus(AHEAD));
            db.batchUpdate("UPDATE job SET next_fire_at = ?, state = ? WHERE id = ?", moves, new int[] {Types.TIMESTAMP_WITH_TIMEZONE, Types.VARCHAR, Types.OTHER});
            db.query("SELECT pg_notify(?, '')", rs -> { }, TASK_READY);
            int active = (int) runs.stream().filter(r -> r.state().equals("ACTIVE") && inserted.contains(r.id())).count();
            return new Result(active, runs.size() - active, lag, next, lost);
        });
    }

    private NewRun run(JobStore.Job j, Instant at, String state, String reason) {
        return new NewRun(Uuid7.next(at.toEpochMilli(), random), j, "time:" + at, at, state, reason);
    }

    /** Guard three: ON CONFLICT DO NOTHING on (job, fire time). Only rows that were really inserted come back and get tasks. */
    private Set<UUID> insertRuns(List<NewRun> runs) {
        return new HashSet<>(db.queryForList("""
                INSERT INTO job_run (id, job_id, trigger_key, scheduled_for, state, reason, finished_at)
                SELECT id, job, key, at, state, reason, CASE WHEN state = 'SKIPPED' THEN clock_timestamp() END
                FROM unnest(?::uuid[], ?::uuid[], ?::text[], ?::timestamptz[], ?::text[], ?::text[]) AS n(id, job, key, at, state, reason)
                ON CONFLICT (job_id, trigger_key) DO NOTHING RETURNING id""", UUID.class,
                runs.stream().map(NewRun::id).toArray(UUID[]::new), runs.stream().map(r -> r.job().id()).toArray(UUID[]::new),
                runs.stream().map(NewRun::key).toArray(String[]::new), runs.stream().map(r -> r.at().toString()).toArray(String[]::new),
                runs.stream().map(NewRun::state).toArray(String[]::new), runs.stream().map(NewRun::reason).toArray(String[]::new)));
    }

    private Map<UUID, List<JobSpec.TaskSpec>> tasksOf(UUID... jobs) {
        Map<UUID, List<JobSpec.TaskSpec>> m = new HashMap<>();
        db.query("SELECT * FROM job_task WHERE job_id = ANY(?) ORDER BY job_id, position",
                rs -> { m.computeIfAbsent(rs.getObject("job_id", UUID.class), k -> new ArrayList<>()).add(JobStore.task(rs)); }, (Object) jobs);
        return m;
    }

    private void insertTasks(List<NewRun> runs, Map<UUID, List<JobSpec.TaskSpec>> tasks, Instant now) {
        List<Object[]> rows = new ArrayList<>();
        for (NewRun r : runs)
            for (JobSpec.TaskSpec k : tasks.get(r.job().id())) {
                Instant from = r.at().plusMillis(Shards.spreadMillis(r.job().id(), r.job().spec().spreadMs()));
                rows.add(new Object[] {Uuid7.next(now.toEpochMilli(), random), r.id(), r.job().spec().name(), k.key(), k.handler(), k.payload(),
                        k.dependsOn().toArray(String[]::new), k.dependsOn().size(), k.dependsOn().isEmpty() ? "READY" : "BLOCKED", r.job().spec().priority(),
                        k.maxAttempts(), k.backoffBaseMs(), k.backoffCapMs(), k.timeoutMs(), JobStore.utc(from)});
            }
        db.batchUpdate("""
                INSERT INTO task_run (id, run_id, job_name, task_key, handler, payload, depends_on, waiting_on, state, priority, max_attempts,
                  backoff_base_ms, backoff_cap_ms, timeout_ms, available_at) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", rows);
    }

    public record Triggered(UUID runId, boolean created) {}

    /** A run on request. The key comes from the caller, so pressing the button twice, or a retry after a timeout, starts one run. */
    public Triggered trigger(JobStore.Job job, String key) {
        return tx.execute(t -> {
            // The same lock as firing takes, so the overlap rule holds between a timed run and a requested one.
            db.query("SELECT 1 FROM job WHERE id = ? FOR UPDATE", rs -> { }, job.id());
            String triggerKey = "request:" + key;
            List<UUID> old = db.queryForList("SELECT id FROM job_run WHERE job_id = ? AND trigger_key = ?", UUID.class, job.id(), triggerKey);
            if (!old.isEmpty()) return new Triggered(old.getFirst(), false);
            boolean busy = !job.spec().allowOverlap()
                    && !db.queryForList("SELECT id FROM job_run WHERE job_id = ? AND state = 'ACTIVE' LIMIT 1", UUID.class, job.id()).isEmpty();
            Instant now = db.queryForObject("SELECT clock_timestamp()", java.sql.Timestamp.class).toInstant();
            NewRun r = new NewRun(Uuid7.next(now.toEpochMilli(), random), job, triggerKey, now, busy ? "SKIPPED" : "ACTIVE", busy ? "the run before is still active" : null);
            insertRuns(List.of(r));
            if (!busy) insertTasks(List.of(r), tasksOf(job.id()), now);
            db.query("SELECT pg_notify(?, '')", rs -> { }, TASK_READY);
            return new Triggered(r.id(), true);
        });
    }

    /** The graph of a stored run, for finding what a failure takes down with it. */
    static Dag dag(Map<String, List<String>> dependsOn) { return new Dag(new LinkedHashMap<>(dependsOn)); }
}
