package com.jkbootup.judge.store;

import com.jkbootup.judge.store.Rows.QueueState;
import com.jkbootup.judge.store.Rows.Task;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The queue of run_task rows: fair order, leases and fencing. All methods expect to run in the caller's transaction. */
@Repository
public class QueueStore {
    private static final String COLUMNS = "id, submission_id, generation, kind, chunk, first_test, last_test, state, attempt, runner";
    private final JdbcClient db;

    public QueueStore(JdbcClient db) { this.db = db; }

    /**
     * Queues the compilation and books the whole submission on the person's account: {@code units} is the cost of everything that will follow, divided by the weight. These are the
     * two lines of FairShare in one statement: the flow's row is its lock, and the returned value minus the cost is the start tag.
     */
    public void addCompile(long submission, int generation, String flow, double units, Instant now) {
        db.sql("""
                with flow as (
                    insert into fair_flow (flow, finish_tag) values (:flow, (select now from fair_clock) + :units)
                    on conflict (flow) do update set finish_tag = greatest(fair_flow.finish_tag, (select now from fair_clock)) + :units
                    returning finish_tag)
                insert into run_task (submission_id, generation, kind, chunk, first_test, last_test, start_tag, created_at)
                select :submission, :generation, 'COMPILE', 0, 0, 0, finish_tag - :units, :now from flow""")
                .param("flow", flow).param("units", units).param("submission", submission).param("generation", generation).param("now", at(now)).update();
    }

    /**
     * Queues tests with the tag of their compilation. They are paid for already, and a program that was started is finished before the same person's next one begins:
     * otherwise thirty programs would all be compiled before the earliest of them got a verdict.
     */
    public void addRun(Task compile, int chunk, int first, int last, Instant now) {
        db.sql("""
                insert into run_task (submission_id, generation, kind, chunk, first_test, last_test, start_tag, created_at)
                select submission_id, generation, 'RUN', :chunk, :first, :last, start_tag, :now from run_task where id = :compile""")
                .param("compile", compile.id()).param("chunk", chunk).param("first", first).param("last", last).param("now", at(now)).update();
    }

    /** Takes the task with the smallest tag that nobody else is taking at this moment. Two runners never wait for each other here. */
    public Optional<Task> claim(String runner, Instant now, Duration lease) {
        Optional<Claimed> c = db.sql("""
                update run_task set state = 'LEASED', attempt = attempt + 1, runner = :runner, lease_until = :until, started_at = coalesce(started_at, :now)
                where id = (select id from run_task where state = 'QUEUED' order by start_tag, id limit 1 for update skip locked)
                returning %s, start_tag""".formatted(COLUMNS))
                .param("runner", runner).param("now", at(now)).param("until", at(now.plus(lease)))
                .query((r, i) -> new Claimed(task(r), r.getDouble("start_tag"))).optional();
        // Moves the queue's clock on. If somebody else is doing so just now, this step is left out: the next claim makes up for it, and nobody waits.
        c.ifPresent(x -> db.sql("""
                update fair_clock set now = greatest(now, :tag)
                where id = (select id from fair_clock where now < :tag for update skip locked)""").param("tag", x.tag()).update());
        return c.map(Claimed::task);
    }

    private record Claimed(Task task, double tag) { }

    public Optional<Task> find(long id) { return db.sql("select " + COLUMNS + " from run_task where id = :id").param("id", id).query((r, i) -> task(r)).optional(); }
    public Optional<Task> lock(long id) { return db.sql("select " + COLUMNS + " from run_task where id = :id for update").param("id", id).query((r, i) -> task(r)).optional(); }

    public List<Task> ofGeneration(long submission, int generation) {
        return db.sql("select " + COLUMNS + " from run_task where submission_id = :s and generation = :g order by kind, chunk").param("s", submission).param("g", generation)
                .query((r, i) -> task(r)).list();
    }

    public boolean extend(long id, int attempt, Instant until) {
        return db.sql("update run_task set lease_until = :until where id = :id and attempt = :attempt and state = 'LEASED'")
                .param("until", at(until)).param("id", id).param("attempt", attempt).update() == 1;
    }

    public void done(long id, Instant now) {
        db.sql("update run_task set state = 'DONE', lease_until = null, finished_at = :now where id = :id").param("now", at(now)).param("id", id).update();
    }

    /** Back to the queue with its old tag, so it is among the next to run. False: it has used up its attempts. */
    public boolean giveBack(long id, int maxAttempts) {
        return db.sql("update run_task set state = case when attempt < :max then 'QUEUED' else 'FAILED' end, lease_until = null where id = :id returning state")
                .param("max", maxAttempts).param("id", id).query(String.class).single().equals("QUEUED");
    }

    public int cancelChunksAfter(long submission, int generation, int chunk) {
        return db.sql("""
                update run_task set state = 'CANCELLED', lease_until = null
                where submission_id = :s and generation = :g and kind = 'RUN' and chunk > :chunk and state in ('QUEUED', 'LEASED')""")
                .param("s", submission).param("g", generation).param("chunk", chunk).update();
    }

    public void cancelAll(long submission) {
        db.sql("update run_task set state = 'CANCELLED', lease_until = null where submission_id = :s and state in ('QUEUED', 'LEASED')").param("s", submission).update();
    }

    public List<Task> expired(Instant now, int limit) {
        return db.sql("select " + COLUMNS + " from run_task where state = 'LEASED' and lease_until < :now order by lease_until limit :limit")
                .param("now", at(now)).param("limit", limit).query((r, i) -> task(r)).list();
    }

    public QueueState state(Instant now) {
        return db.sql("""
                select (select count(*) from run_task where state = 'QUEUED') queued,
                       (select count(*) from run_task where state = 'LEASED') running,
                       (select coalesce(extract(epoch from :now - min(created_at)), 0) from run_task where state = 'QUEUED') oldest,
                       (select coalesce(avg(extract(epoch from finished_at - started_at)), 1) from run_task where state = 'DONE' and finished_at > :since) seconds,
                       (select count(distinct runner) from run_task where state = 'LEASED' or (state = 'DONE' and finished_at > :since)) runners""")
                .param("now", at(now)).param("since", at(now.minusSeconds(120)))
                .query((r, i) -> new QueueState(r.getLong(1), r.getLong(2), Math.max(0, r.getDouble(3)), r.getDouble(4), r.getLong(5))).single();
    }

    private static Task task(ResultSet r) throws SQLException {
        return new Task(r.getLong("id"), r.getLong("submission_id"), r.getInt("generation"), r.getString("kind"), r.getInt("chunk"), r.getInt("first_test"),
                r.getInt("last_test"), r.getString("state"), r.getInt("attempt"), r.getString("runner"));
    }

    static OffsetDateTime at(Instant i) { return i.atOffset(ZoneOffset.UTC); }
}
