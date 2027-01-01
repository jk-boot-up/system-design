package com.jkbootup.scheduler.store;

import com.jkbootup.scheduler.core.MisfirePolicy;
import com.jkbootup.scheduler.core.Shards;
import com.jkbootup.scheduler.core.TimeSource;
import com.jkbootup.scheduler.core.Uuid7;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/** Job definitions, and the history of their runs as the API shows it. */
@Repository
public class JobStore {
    /** Tells the owner of the shard to look at this job now. Only a hint: a lost one is made good by the owner's regular load. */
    public static final String JOB_CHANGED = "job_changed";

    public record Job(UUID id, String tenant, JobSpec spec, int shard, String state, Instant nextFireAt) {}
    public record Run(UUID id, String jobName, String triggerKey, Instant scheduledFor, String state, String reason, Instant createdAt, Instant finishedAt) {}
    public record Task(UUID id, String key, String handler, List<String> dependsOn, String state, int attempt, int maxAttempts, Instant availableAt,
                       Long fencingToken, String workerId, Instant startedAt, Instant finishedAt, String lastError) {}
    public record Attempt(UUID taskId, int attempt, long fencingToken, String workerId, Instant startedAt, Instant endedAt, String outcome, String error) {}

    public static class TooManyJobs extends RuntimeException {}

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final TimeSource time;
    private final RandomGenerator random;

    public JobStore(JdbcClient db, TransactionTemplate tx, TimeSource time, RandomGenerator random) {
        this.db = db; this.tx = tx; this.time = time; this.random = random;
    }

    /** Creates the job or replaces its definition. Sending the same request twice gives the same job, so a client may simply retry. */
    public Job put(String tenant, JobSpec s, int maxJobs) {
        return tx.execute(t -> {
            // A one-off time that has just passed still counts: ask for the first fire time after "long ago", and let the misfire policy judge it.
            Instant next = (s.runAt() != null ? s.schedule().next(Instant.MIN) : s.schedule().next(time.now())).orElse(null);
            Optional<Job> old = find(tenant, s.name(), true);
            UUID id = old.map(Job::id).orElseGet(() -> Uuid7.next(time.millis(), random));
            if (old.isPresent()) {
                JobSpec o = old.get().spec();
                boolean sameTimes = java.util.Objects.equals(o.cron(), s.cron()) && o.zone().equals(s.zone()) && java.util.Objects.equals(o.runAt(), s.runAt());
                if (sameTimes) next = old.get().nextFireAt();        // an unchanged schedule keeps its place: a retry must not skip or repeat a fire time
                db.sql("""
                        UPDATE job SET cron=:cron, zone=:zone, run_at=:runAt, misfire_policy=:policy, misfire_grace_ms=:grace, max_catch_up=:catchUp,
                          allow_overlap=:overlap, spread_ms=:spread, priority=:priority, next_fire_at=:next, updated_at=now(),
                          state = CASE WHEN state = 'DONE' AND NOT :same THEN 'ACTIVE' ELSE state END
                        WHERE id=:id""").params(params(s, next)).param("id", id).param("same", sameTimes).update();
                db.sql("DELETE FROM job_task WHERE job_id=:id").param("id", id).update();
            } else {
                int jobs = db.sql("SELECT count(*) FROM job WHERE tenant=:t").param("t", tenant).query(Integer.class).single();
                if (jobs >= maxJobs) throw new TooManyJobs();
                db.sql("""
                        INSERT INTO job (id, tenant, name, shard, cron, zone, run_at, misfire_policy, misfire_grace_ms, max_catch_up, allow_overlap,
                          spread_ms, priority, state, next_fire_at)
                        VALUES (:id, :tenant, :name, :shard, :cron, :zone, :runAt, :policy, :grace, :catchUp, :overlap, :spread, :priority, 'ACTIVE', :next)""")
                        .params(params(s, next)).param("id", id).param("tenant", tenant).param("name", s.name()).param("shard", Shards.of(id)).update();
            }
            int position = 0;
            for (JobSpec.TaskSpec k : s.tasks())
                db.sql("INSERT INTO job_task VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?)")
                        .params(id, k.key(), position++, k.handler(), k.payload(), k.dependsOn().toArray(String[]::new), k.maxAttempts(), k.backoffBaseMs(),
                                k.backoffCapMs(), k.timeoutMs()).update();
            changed(id);
            return find(tenant, s.name(), false).orElseThrow();
        });
    }

    private static java.util.Map<String, Object> params(JobSpec s, Instant next) {
        var m = new java.util.HashMap<String, Object>();
        m.put("cron", s.cron()); m.put("zone", s.zone()); m.put("runAt", utc(s.runAt())); m.put("policy", s.misfirePolicy().name());
        m.put("grace", s.misfireGraceMs()); m.put("catchUp", s.maxCatchUp()); m.put("overlap", s.allowOverlap()); m.put("spread", s.spreadMs());
        m.put("priority", s.priority()); m.put("next", utc(next));
        return m;
    }

    private void changed(UUID id) { db.sql("SELECT pg_notify(?, ?)").params(JOB_CHANGED, id.toString()).query(rs -> { }); }

    public Optional<Job> find(String tenant, String name, boolean lock) {
        return db.sql("SELECT * FROM job WHERE tenant=:t AND name=:n" + (lock ? " FOR UPDATE" : "")).param("t", tenant).param("n", name)
                .query((rs, i) -> job(rs)).optional().map(this::withTasks);
    }

    /** Jobs in order of name, starting after {@code after}: the place in the list stays right while jobs come and go. Tasks are left out. */
    public List<Job> list(String tenant, String after, int limit) {
        return db.sql("SELECT * FROM job WHERE tenant=:t AND name > :after ORDER BY name LIMIT :limit")
                .param("t", tenant).param("after", after).param("limit", limit).query((rs, i) -> job(rs)).list();
    }

    private Job withTasks(Job j) {
        List<JobSpec.TaskSpec> tasks = db.sql("SELECT * FROM job_task WHERE job_id=? ORDER BY position").param(j.id()).query((rs, i) -> task(rs)).list();
        JobSpec s = j.spec();
        return new Job(j.id(), j.tenant(), new JobSpec(s.name(), s.cron(), s.zone(), s.runAt(), s.misfirePolicy(), s.misfireGraceMs(), s.maxCatchUp(),
                s.allowOverlap(), s.spreadMs(), s.priority(), tasks), j.shard(), j.state(), j.nextFireAt());
    }

    static JobSpec.TaskSpec task(ResultSet rs) throws SQLException {
        return new JobSpec.TaskSpec(rs.getString("task_key"), rs.getString("handler"), rs.getString("payload"), strings(rs, "depends_on"),
                rs.getInt("max_attempts"), rs.getInt("backoff_base_ms"), rs.getInt("backoff_cap_ms"), rs.getInt("timeout_ms"));
    }

    static Job job(ResultSet rs) throws SQLException {
        JobSpec spec = new JobSpec(rs.getString("name"), rs.getString("cron"), rs.getString("zone"), instant(rs, "run_at"),
                MisfirePolicy.valueOf(rs.getString("misfire_policy")), rs.getInt("misfire_grace_ms"), rs.getInt("max_catch_up"),
                rs.getBoolean("allow_overlap"), rs.getInt("spread_ms"), rs.getInt("priority"), List.of());
        return new Job(rs.getObject("id", UUID.class), rs.getString("tenant"), spec, rs.getInt("shard"), rs.getString("state"), instant(rs, "next_fire_at"));
    }

    public boolean delete(String tenant, String name) {
        return db.sql("DELETE FROM job WHERE tenant=? AND name=?").params(tenant, name).update() == 1;
    }

    public Optional<Job> pause(String tenant, String name) {
        db.sql("UPDATE job SET state='PAUSED', updated_at=now() WHERE tenant=? AND name=? AND state='ACTIVE'").params(tenant, name).update();
        return find(tenant, name, false);
    }

    /** Fire times that passed during a pause are not made up: a pause is a decision, not an outage. */
    public Optional<Job> resume(String tenant, String name) {
        return tx.execute(t -> {
            Optional<Job> j = find(tenant, name, true);
            if (j.isPresent() && j.get().state().equals("PAUSED")) {
                Instant next = j.get().spec().schedule().next(time.now()).orElse(null);
                String state = next == null && j.get().spec().runAt() != null ? "DONE" : "ACTIVE";
                db.sql("UPDATE job SET state=?, next_fire_at=?, updated_at=now() WHERE id=?").params(state, utc(next), j.get().id()).update();
                changed(j.get().id());
                return find(tenant, name, false);
            }
            return j;
        });
    }

    public List<Run> runs(UUID jobId, int limit) {
        return db.sql("""
                SELECT r.*, j.name FROM job_run r JOIN job j ON j.id = r.job_id WHERE r.job_id=? ORDER BY r.scheduled_for DESC, r.id DESC LIMIT ?""")
                .params(jobId, limit).query((rs, i) -> run(rs)).list();
    }

    public Optional<Run> run(String tenant, UUID runId) {
        return db.sql("SELECT r.*, j.name FROM job_run r JOIN job j ON j.id = r.job_id WHERE r.id=? AND j.tenant=?").params(runId, tenant)
                .query((rs, i) -> run(rs)).optional();
    }

    private static Run run(ResultSet rs) throws SQLException {
        return new Run(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("trigger_key"), instant(rs, "scheduled_for"), rs.getString("state"),
                rs.getString("reason"), instant(rs, "created_at"), instant(rs, "finished_at"));
    }

    public List<Task> tasks(UUID runId) {
        return db.sql("SELECT * FROM task_run WHERE run_id=? ORDER BY id").param(runId).query((rs, i) -> new Task(rs.getObject("id", UUID.class),
                rs.getString("task_key"), rs.getString("handler"), strings(rs, "depends_on"), rs.getString("state"), rs.getInt("attempt"),
                rs.getInt("max_attempts"), instant(rs, "available_at"), rs.getObject("fencing_token", Long.class), rs.getString("worker_id"),
                instant(rs, "started_at"), instant(rs, "finished_at"), rs.getString("last_error"))).list();
    }

    public List<Attempt> attempts(UUID runId) {
        return db.sql("SELECT a.* FROM task_attempt a JOIN task_run t ON t.id = a.task_run_id WHERE t.run_id=? ORDER BY a.fencing_token").param(runId)
                .query((rs, i) -> new Attempt(rs.getObject("task_run_id", UUID.class), rs.getInt("attempt"), rs.getLong("fencing_token"),
                        rs.getString("worker_id"), instant(rs, "started_at"), instant(rs, "ended_at"), rs.getString("outcome"), rs.getString("error"))).list();
    }

    static List<String> strings(ResultSet rs, String column) throws SQLException { return List.of((String[]) rs.getArray(column).getArray()); }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    static OffsetDateTime utc(Instant i) { return i == null ? null : i.atOffset(ZoneOffset.UTC); }
}
