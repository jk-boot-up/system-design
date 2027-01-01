package com.jkbootup.judge.store;

import static com.jkbootup.judge.store.QueueStore.at;

import com.jkbootup.judge.core.Fingerprints.Print;
import com.jkbootup.judge.core.Language;
import com.jkbootup.judge.core.Scoreboard.Attempt;
import com.jkbootup.judge.core.Scoreboard.Cell;
import com.jkbootup.judge.core.Verdict;
import com.jkbootup.judge.store.Rows.Contest;
import com.jkbootup.judge.store.Rows.ProblemRow;
import com.jkbootup.judge.store.Rows.Submission;
import com.jkbootup.judge.store.Rows.TestCase;
import com.jkbootup.judge.store.Rows.TestResult;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Problems, submissions, contests. */
@Repository
public class JudgeStore {
    private static final String SUBMISSION = "id, user_id, problem_id, contest_id, language, source, generation, state, verdict, failed_test, cpu_millis, memory_kb, message, submitted_at, finished_at";
    private final JdbcClient db;

    public JudgeStore(JdbcClient db) { this.db = db; }

    // ---------- problems ----------
    public String putBlob(byte[] content) {
        String sha = sha256(content);
        db.sql("insert into blob (sha256, content) values (:s, :c) on conflict do nothing").param("s", sha).param("c", content).update();
        return sha;
    }

    public Optional<byte[]> blob(String sha) { return db.sql("select content from blob where sha256 = :s").param("s", sha).query((r, i) -> r.getBytes(1)).optional(); }

    public Optional<Long> addProblem(ProblemRow p) {
        return db.sql("""
                insert into problem (slug, title, statement, cpu_millis, memory_mb, checker, epsilon) values (:slug, :title, :statement, :cpu, :memory, :checker, :epsilon)
                on conflict (slug) do nothing returning id""").param("slug", p.slug()).param("title", p.title()).param("statement", p.statement()).param("cpu", p.cpuMillis())
                .param("memory", p.memoryMb()).param("checker", p.checker()).param("epsilon", p.epsilon()).query(Long.class).optional();
    }

    public void putTest(long problem, int no, boolean sample, String inputSha, String expectedSha) {
        db.sql("""
                insert into test_case (problem_id, no, sample, input_sha, expected_sha) values (:p, :no, :sample, :i, :e)
                on conflict (problem_id, no) do update set input_sha = excluded.input_sha, expected_sha = excluded.expected_sha""")
                .param("p", problem).param("no", no).param("sample", sample).param("i", inputSha).param("e", expectedSha).update();
    }

    public List<ProblemRow> problems() { return db.sql("select * from problem order by id").query((r, i) -> problem(r)).list(); }
    public Optional<ProblemRow> problem(String slug) { return db.sql("select * from problem where slug = :s").param("s", slug).query((r, i) -> problem(r)).optional(); }
    public ProblemRow problem(long id) { return db.sql("select * from problem where id = :i").param("i", id).query((r, i) -> problem(r)).single(); }

    public List<TestCase> tests(long problem) {
        return db.sql("select no, sample, input_sha, expected_sha from test_case where problem_id = :p order by no").param("p", problem)
                .query((r, i) -> new TestCase(r.getInt(1), r.getBoolean(2), r.getString(3), r.getString(4))).list();
    }

    // ---------- submissions ----------
    /** Empty when this person already used the key: the caller then returns the earlier submission. */
    public Optional<Long> addSubmission(String user, long problem, Long contest, Language language, String source, String key, Instant now) {
        return db.sql("""
                insert into submission (user_id, problem_id, contest_id, language, source, idempotency_key, submitted_at) values (:u, :p, :c, :l, :s, :k, :now)
                on conflict (user_id, idempotency_key) do nothing returning id""").param("u", user).param("p", problem).param("c", contest).param("l", language.name())
                .param("s", source).param("k", key).param("now", at(now)).query(Long.class).optional();
    }

    public Optional<Submission> byKey(String user, String key) {
        return db.sql("select " + SUBMISSION + " from submission where user_id = :u and idempotency_key = :k").param("u", user).param("k", key).query((r, i) -> submission(r)).optional();
    }

    public Optional<Submission> submission(long id) { return db.sql("select " + SUBMISSION + " from submission where id = :i").param("i", id).query((r, i) -> submission(r)).optional(); }
    public Submission lockSubmission(long id) { return db.sql("select " + SUBMISSION + " from submission where id = :i for update").param("i", id).query((r, i) -> submission(r)).single(); }

    public List<Submission> ofUser(String user, int limit) {
        return db.sql("select " + SUBMISSION + " from submission where user_id = :u order by id desc limit :n").param("u", user).param("n", limit).query((r, i) -> submission(r)).list();
    }

    public int pending(String user) { return db.sql("select count(*) from submission where user_id = :u and state <> 'FINISHED'").param("u", user).query(Integer.class).single(); }

    public void progress(long id, int generation, String from, String to) {
        db.sql("update submission set state = :to where id = :i and generation = :g and state = :from").param("to", to).param("i", id).param("g", generation).param("from", from).update();
    }

    public void finish(long id, Verdict v, Integer failedTest, String message, Instant now) {
        db.sql("""
                update submission s set state = 'FINISHED', verdict = :v, failed_test = :t, message = :m, finished_at = :now,
                    cpu_millis = (select max(cpu_millis) from test_result r where r.submission_id = s.id and r.generation = s.generation),
                    memory_kb  = (select max(memory_kb)  from test_result r where r.submission_id = s.id and r.generation = s.generation)
                where id = :i""").param("v", v.name()).param("t", failedTest).param("m", message).param("now", at(now)).param("i", id).update();
        db.sql("delete from artifact where submission_id = :i").param("i", id).update();
    }

    public int nextGeneration(long id) {
        return db.sql("""
                update submission set generation = generation + 1, state = 'QUEUED', verdict = null, failed_test = null, cpu_millis = null, memory_kb = null, message = null, finished_at = null
                where id = :i returning generation""").param("i", id).query(Integer.class).single();
    }

    public List<Long> finishedOf(long problem) {
        return db.sql("select id from submission where problem_id = :p and state = 'FINISHED' order by id").param("p", problem).query(Long.class).list();
    }

    // ---------- results ----------
    public void putArtifact(long submission, int generation, Map<String, byte[]> files) {
        files.forEach((name, content) -> db.sql("insert into artifact (submission_id, generation, name, content) values (:s, :g, :n, :c)")
                .param("s", submission).param("g", generation).param("n", name).param("c", content).update());
    }

    public Map<String, byte[]> artifact(long submission, int generation) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        db.sql("select name, content from artifact where submission_id = :s and generation = :g").param("s", submission).param("g", generation)
                .query((ResultSet r) -> { files.put(r.getString(1), r.getBytes(2)); });
        return files;
    }

    public void putResult(long submission, int generation, TestResult t) {
        db.sql("""
                insert into test_result (submission_id, generation, no, verdict, cpu_millis, wall_millis, memory_kb, runs, detail) values (:s, :g, :no, :v, :cpu, :wall, :mem, :runs, :d)
                on conflict do nothing""").param("s", submission).param("g", generation).param("no", t.no()).param("v", t.verdict().name()).param("cpu", t.cpuMillis())
                .param("wall", t.wallMillis()).param("mem", t.memoryKb()).param("runs", t.runs()).param("d", t.detail()).update();
    }

    public List<TestResult> results(long submission, int generation) {
        return db.sql("select * from test_result where submission_id = :s and generation = :g order by no").param("s", submission).param("g", generation)
                .query((r, i) -> new TestResult(r.getInt("no"), Verdict.valueOf(r.getString("verdict")), r.getLong("cpu_millis"), r.getLong("wall_millis"), r.getLong("memory_kb"),
                        r.getInt("runs"), r.getString("detail"))).list();
    }

    // ---------- contests ----------
    public long addContest(String name, Instant start, Instant end, Instant freeze, int penalty) {
        return db.sql("insert into contest (name, starts_at, ends_at, freeze_at, penalty_minutes) values (:n, :s, :e, :f, :p) returning id")
                .param("n", name).param("s", at(start)).param("e", at(end)).param("f", at(freeze)).param("p", penalty).query(Long.class).single();
    }

    public void addContestProblem(long contest, String label, long problem) {
        db.sql("insert into contest_problem (contest_id, label, problem_id) values (:c, :l, :p)").param("c", contest).param("l", label).param("p", problem).update();
    }

    public Optional<Contest> contest(long id) {
        return db.sql("select * from contest where id = :i").param("i", id).query((r, i) -> new Contest(r.getLong("id"), r.getString("name"), instant(r, "starts_at"), instant(r, "ends_at"),
                instant(r, "freeze_at"), r.getInt("penalty_minutes"), r.getBoolean("revealed"))).optional();
    }

    public Map<Long, String> labels(long contest) {
        Map<Long, String> labels = new LinkedHashMap<>();
        db.sql("select problem_id, label from contest_problem where contest_id = :c order by label").param("c", contest).query((ResultSet r) -> { labels.put(r.getLong(1), r.getString(2)); });
        return labels;
    }

    public void join(long contest, String user) { db.sql("insert into participant (contest_id, user_id) values (:c, :u) on conflict do nothing").param("c", contest).param("u", user).update(); }
    public boolean takesPart(long contest, String user) {
        return db.sql("select exists (select 1 from participant where contest_id = :c and user_id = :u)").param("c", contest).param("u", user).query(Boolean.class).single();
    }
    public void reveal(long contest) { db.sql("update contest set revealed = true where id = :c").param("c", contest).update(); }

    /** Creates the cell if needed and locks it, so that two verdicts for the same cell are counted one after the other. */
    public void lockCell(long contest, String user, long problem) {
        db.sql("insert into scoreboard_cell (contest_id, user_id, problem_id) values (:c, :u, :p) on conflict (contest_id, user_id, problem_id) do update set user_id = excluded.user_id")
                .param("c", contest).param("u", user).param("p", problem).update();
    }

    public List<Attempt> attempts(long contest, String user, long problem) {
        return db.sql("select id, submitted_at, verdict from submission where contest_id = :c and user_id = :u and problem_id = :p").param("c", contest).param("u", user).param("p", problem)
                .query((r, i) -> new Attempt(r.getLong(1), instant(r, "submitted_at"), verdict(r))).list();
    }

    public void putCell(long contest, String user, long problem, Cell real, Cell shown) {
        db.sql("""
                update scoreboard_cell set wrong = :w, solved_minute = :s, pending = :p, public_wrong = :pw, public_solved_minute = :ps, public_pending = :pp
                where contest_id = :c and user_id = :u and problem_id = :prob""").param("w", real.wrong()).param("s", real.solvedMinute()).param("p", real.pending())
                .param("pw", shown.wrong()).param("ps", shown.solvedMinute()).param("pp", shown.pending()).param("c", contest).param("u", user).param("prob", problem).update();
    }

    /** Everybody who takes part, with their cells by problem label. */
    public Map<String, Map<String, Cell>> cells(long contest, boolean real) {
        String p = real ? "" : "public_";
        Map<String, Map<String, Cell>> cells = new HashMap<>();
        db.sql("""
                select t.user_id, cp.label, c.%swrong wrong, c.%ssolved_minute solved, c.%spending pending from participant t
                left join scoreboard_cell c on c.contest_id = t.contest_id and c.user_id = t.user_id
                left join contest_problem cp on cp.contest_id = c.contest_id and cp.problem_id = c.problem_id
                where t.contest_id = :c""".formatted(p, p, p)).param("c", contest).query((ResultSet r) -> {
                    var mine = cells.computeIfAbsent(r.getString(1), u -> new HashMap<>());
                    if (r.getString(2) != null) mine.put(r.getString(2), new Cell(r.getInt("wrong"), (Integer) r.getObject("solved"), r.getInt("pending")));
                });
        return cells;
    }

    // ---------- similarity ----------
    public void putFingerprint(Submission s, long[] hashes) {
        db.sql("insert into fingerprint (submission_id, contest_id, problem_id, user_id, hashes) values (:i, :c, :p, :u, :h) on conflict (submission_id) do nothing").param("i", s.id())
                .param("c", s.contestId()).param("p", s.problemId()).param("u", s.userId()).param("h", java.util.Arrays.stream(hashes).boxed().toArray(Long[]::new)).update();
    }

    public Map<Long, List<Print>> fingerprints(long contest) {
        record Of(long problem, Print print) { }
        return db.sql("select submission_id, problem_id, user_id, hashes from fingerprint where contest_id = :c order by submission_id").param("c", contest).query((r, i) -> {
            Array a = r.getArray(4);
            return new Of(r.getLong(2), new Print(r.getLong(1), r.getString(3), java.util.Arrays.stream((Long[]) a.getArray()).mapToLong(Long::longValue).toArray()));
        }).list().stream().collect(java.util.stream.Collectors.groupingBy(Of::problem, java.util.stream.Collectors.mapping(Of::print, java.util.stream.Collectors.toList())));
    }

    /** Sent when the transaction commits, and not at all if it rolls back. */
    public void signal(String channel, String payload) { db.sql("select pg_notify(:c, :p)").param("c", channel).param("p", payload).query((r, i) -> 0).list(); }

    private static ProblemRow problem(ResultSet r) throws SQLException {
        return new ProblemRow(r.getLong("id"), r.getString("slug"), r.getString("title"), r.getString("statement"), r.getInt("cpu_millis"), r.getInt("memory_mb"), r.getString("checker"), r.getDouble("epsilon"));
    }

    private static Submission submission(ResultSet r) throws SQLException {
        return new Submission(r.getLong("id"), r.getString("user_id"), r.getLong("problem_id"), (Long) r.getObject("contest_id"), Language.valueOf(r.getString("language")), r.getString("source"),
                r.getInt("generation"), r.getString("state"), verdict(r), (Integer) r.getObject("failed_test"), (Long) r.getObject("cpu_millis"), (Long) r.getObject("memory_kb"),
                r.getString("message"), instant(r, "submitted_at"), instant(r, "finished_at"));
    }

    private static Verdict verdict(ResultSet r) throws SQLException {
        String v = r.getString("verdict");
        return v == null ? null : Verdict.valueOf(v);
    }

    private static Instant instant(ResultSet r, String column) throws SQLException {
        OffsetDateTime t = r.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    public static String sha256(byte[] b) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
