package com.jkbootup.judge.service;

import com.jkbootup.judge.JudgeProperties;
import com.jkbootup.judge.core.FairShare;
import com.jkbootup.judge.core.Fingerprints;
import com.jkbootup.judge.core.Language;
import com.jkbootup.judge.core.Scoreboard;
import com.jkbootup.judge.core.TestPlan;
import com.jkbootup.judge.core.TestPlan.Chunk;
import com.jkbootup.judge.core.TestPlan.Progress;
import com.jkbootup.judge.core.TestPlan.State;
import com.jkbootup.judge.core.Verdict;
import com.jkbootup.judge.store.JudgeStore;
import com.jkbootup.judge.store.QueueStore;
import com.jkbootup.judge.store.Rows.Contest;
import com.jkbootup.judge.store.Rows.ProblemRow;
import com.jkbootup.judge.store.Rows.Submission;
import com.jkbootup.judge.store.Rows.Task;
import com.jkbootup.judge.store.Rows.TestCase;
import com.jkbootup.judge.store.Rows.TestResult;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The life of a submission: accepted, compiled, fanned out over runners, brought back to one verdict. Every step is one short transaction, and no transaction is ever
 * open while a program runs. Locks are always taken in the order submission, task, scoreboard cell.
 */
@Service
public class JudgeService {
    private static final Logger log = LoggerFactory.getLogger(JudgeService.class);

    private final JudgeStore store;
    private final QueueStore queue;
    private final Signals signals;
    private final TransactionTemplate tx;
    private final JudgeProperties limits;
    private final Clock clock;
    private final MeterRegistry metrics;

    public JudgeService(JudgeStore store, QueueStore queue, Signals signals, TransactionTemplate tx, JudgeProperties limits, Clock clock, MeterRegistry metrics) {
        this.store = store;
        this.queue = queue;
        this.signals = signals;
        this.tx = tx;
        this.limits = limits;
        this.clock = clock;
        this.metrics = metrics;
    }

    // ---------- people ----------
    public record Accepted(Submission submission, boolean created) { }

    public Accepted submit(String user, String slug, Long contestId, Language language, String source, String key) {
        if (source.getBytes(StandardCharsets.UTF_8).length > limits.maxSourceBytes()) throw new Problem(413, "source-too-large", "A source may have " + limits.maxSourceBytes() + " bytes.");
        if (source.indexOf('\0') >= 0) throw new Problem(400, "invalid-source", "A source is text without zero characters.");
        ProblemRow problem = store.problem(slug).orElseThrow(() -> Problem.notFound("The problem"));
        return tx.execute(t -> {
            Instant now = clock.instant();
            Optional<Submission> earlier = store.byKey(user, key);
            if (earlier.isPresent()) return repeated(earlier.get(), problem, source);
            if (store.pending(user) >= limits.maxPendingPerUser()) {
                throw new Problem(429, "too-many-pending", "You already have " + limits.maxPendingPerUser() + " submissions waiting. Send the next one when a verdict is there.");
            }
            if (contestId != null) checkContest(contestId, user, problem.id(), now);
            Optional<Long> id = store.addSubmission(user, problem.id(), contestId, language, source, key, now);
            if (id.isEmpty()) return repeated(store.byKey(user, key).orElseThrow(), problem, source);      // the same key at the same moment
            queue.addCompile(id.get(), 1, user, cost(problem.id()) / (contestId != null ? FairShare.CONTEST : FairShare.PRACTICE), now);
            if (contestId != null) refreshCell(contestId, user, problem.id());
            store.signal(Signals.TASK, "");
            metrics.counter("judge.submissions", "language", language.name()).increment();
            return new Accepted(store.submission(id.get()).orElseThrow(), true);
        });
    }

    private static Accepted repeated(Submission s, ProblemRow problem, String source) {
        if (s.problemId() != problem.id() || !s.source().equals(source)) throw new Problem(422, "idempotency-key-reused", "This key was used for a different submission.");
        return new Accepted(s, false);
    }

    private void checkContest(long contestId, String user, long problem, Instant now) {
        Contest c = store.contest(contestId).orElseThrow(() -> Problem.notFound("The contest"));
        if (!store.labels(contestId).containsKey(problem)) throw new Problem(409, "not-in-contest", "This problem is not part of the contest.");
        if (!store.takesPart(contestId, user)) throw new Problem(403, "not-registered", "Register for the contest before you submit.");
        if (now.isBefore(c.startsAt()) || !now.isBefore(c.endsAt())) throw new Problem(409, "contest-closed", "The contest runs from " + c.startsAt() + " to " + c.endsAt() + ".");
    }

    /** One unit for compiling and one for each test. An estimate is enough: the order only has to be fair on average. */
    private double cost(long problem) { return 1 + store.tests(problem).size(); }

    /** Returns at once when the verdict is known, otherwise waits for it up to {@code atMost}. Holds no database connection while waiting. */
    public Submission await(long id, Duration atMost) throws InterruptedException {
        long until = System.nanoTime() + atMost.toNanos();
        Semaphore signal = signals.watch(id);
        try {
            while (true) {
                Submission s = store.submission(id).orElseThrow(() -> Problem.notFound("The submission"));
                long left = until - System.nanoTime();
                if (s.verdict() != null || left <= 0) return s;
                signal.tryAcquire(Math.min(left, 2_000_000_000L), TimeUnit.NANOSECONDS);
            }
        } finally {
            signals.unwatch(id);
        }
    }

    // ---------- runners ----------
    public record Work(Task task, Submission submission, ProblemRow problem, List<TestCase> tests, Map<String, byte[]> files) { }

    public Optional<Work> claim(String runner, Duration atMost) throws InterruptedException {
        long until = System.nanoTime() + atMost.toNanos();
        while (true) {
            Optional<Task> task = tx.execute(t -> queue.claim(runner, clock.instant(), limits.lease()));
            if (task.isPresent()) return Optional.of(prepare(task.get()));
            long left = until - System.nanoTime();
            if (left <= 0) return Optional.empty();
            signals.awaitWork(Duration.ofNanos(Math.min(left, 1_000_000_000L)));
        }
    }

    private Work prepare(Task task) {
        Submission s = store.submission(task.submissionId()).orElseThrow();
        ProblemRow p = store.problem(s.problemId());
        if (task.kind().equals("COMPILE")) {
            store.progress(s.id(), task.generation(), "QUEUED", "COMPILING");       // outside the claim: only for people to look at
            return new Work(task, s, p, List.of(), Map.of());
        }
        List<TestCase> tests = store.tests(p.id()).stream().filter(c -> c.no() >= task.firstTest() && c.no() <= task.lastTest()).toList();
        return new Work(task, s, p, tests, store.artifact(s.id(), task.generation()));
    }

    public void heartbeat(long taskId, int attempt) {
        if (!queue.extend(taskId, attempt, clock.instant().plus(limits.lease()))) throw stale();
    }

    public record Report(int attempt, Boolean compiled, String message, Map<String, byte[]> files, List<TestResult> tests) { }

    /**
     * Takes a result once. The attempt number is the fence: a runner that was silent too long, and whose task somebody else has by now, is refused. The same result
     * sent twice is answered with success the second time, because the first answer may have been lost on the way.
     */
    public void result(long taskId, Report report) {
        long submissionId = queue.find(taskId).orElseThrow(() -> Problem.notFound("The task")).submissionId();
        tx.executeWithoutResult(t -> {
            Submission s = store.lockSubmission(submissionId);
            Task task = queue.lock(taskId).orElseThrow();
            if (task.attempt() != report.attempt()) throw stale();
            if (task.state().equals("DONE")) return;
            if (!task.state().equals("LEASED") || task.generation() != s.generation()) throw stale();
            Instant now = clock.instant();
            queue.done(taskId, now);
            if (task.kind().equals("COMPILE")) compiled(s, task, report, now);
            else ran(s, task, report.tests(), now);
        });
    }

    private void compiled(Submission s, Task compile, Report report, Instant now) {
        if (!Boolean.TRUE.equals(report.compiled())) {
            finish(s, Verdict.COMPILE_ERROR, null, cut(report.message()), now);
            return;
        }
        store.putArtifact(s.id(), s.generation(), report.files());
        store.progress(s.id(), s.generation(), s.state(), "RUNNING");
        for (Chunk c : TestPlan.split(store.tests(s.problemId()).size(), limits.testsPerTask())) {
            queue.addRun(compile, c.no(), c.first(), c.last(), now);
            store.signal(Signals.TASK, Integer.toString(c.no()));       // PostgreSQL merges equal signals of one transaction, so each is different
        }
    }

    private void ran(Submission s, Task task, List<TestResult> tests, Instant now) {
        Optional<TestResult> failed = tests.stream().filter(r -> r.verdict() != Verdict.ACCEPTED).findFirst();
        if (failed.isEmpty() && tests.size() != task.lastTest() - task.firstTest() + 1) throw new Problem(422, "incomplete-result", "Results are missing for some tests.");
        if (tests.stream().anyMatch(r -> r.no() < task.firstTest() || r.no() > task.lastTest())) throw new Problem(422, "foreign-result", "A result does not belong to this task.");
        tests.forEach(r -> store.putResult(s.id(), s.generation(), r));
        if (failed.isPresent()) queue.cancelChunksAfter(s.id(), s.generation(), task.chunk());
        List<Progress> progress = queue.ofGeneration(s.id(), s.generation()).stream().filter(x -> x.kind().equals("RUN"))
                .map(x -> new Progress(new Chunk(x.chunk(), x.firstTest(), x.lastTest()), x.state().equals("DONE") ? State.DONE : x.state().equals("CANCELLED") ? State.CANCELLED : State.OPEN)).toList();
        Map<Integer, Verdict> failures = store.results(s.id(), s.generation()).stream().filter(r -> r.verdict() != Verdict.ACCEPTED).collect(Collectors.toMap(TestResult::no, TestResult::verdict));
        TestPlan.decide(progress, failures).ifPresent(d -> finish(s, d.verdict(), d.failedTest(), null, now));
    }

    private void finish(Submission s, Verdict verdict, Integer failedTest, String message, Instant now) {
        store.finish(s.id(), verdict, failedTest, message, now);
        if (s.contestId() != null) {
            refreshCell(s.contestId(), s.userId(), s.problemId());
            if (verdict == Verdict.ACCEPTED) store.putFingerprint(s, Fingerprints.of(s.language(), s.source()));
        }
        store.signal(Signals.VERDICT, Long.toString(s.id()));
        metrics.counter("judge.verdicts", "verdict", verdict.name()).increment();
        metrics.timer("judge.time.to.verdict", "lane", s.generation() > 1 ? "rejudge" : s.contestId() != null ? "contest" : "practice").record(Duration.between(s.submittedAt(), now));
    }

    private void refreshCell(long contestId, String user, long problem) {
        Contest c = store.contest(contestId).orElseThrow();
        store.lockCell(contestId, user, problem);
        var attempts = store.attempts(contestId, user, problem);
        store.putCell(contestId, user, problem, Scoreboard.cell(attempts, c.startsAt(), null), Scoreboard.cell(attempts, c.startsAt(), c.freezeAt()));
    }

    /** The runner could not do it (its sandbox died, for example). Somebody else tries at once. */
    public void release(long taskId, int attempt, String reason) {
        log.warn("task {} attempt {} given back: {}", taskId, attempt, reason);
        retry(taskId, attempt);
    }

    /** Finds runners that fell silent. Every node does this; the locks make it safe. */
    public int sweep() {
        List<Task> silent = queue.expired(clock.instant(), 100);
        for (Task t : silent) {
            log.warn("lease of task {} attempt {} on {} ran out", t.id(), t.attempt(), t.runner());
            retry(t.id(), t.attempt());
        }
        return silent.size();
    }

    private void retry(long taskId, int attempt) {
        long submissionId = queue.find(taskId).orElseThrow(() -> Problem.notFound("The task")).submissionId();
        tx.executeWithoutResult(t -> {
            Submission s = store.lockSubmission(submissionId);
            Task task = queue.lock(taskId).orElseThrow();
            if (task.attempt() != attempt || !task.state().equals("LEASED")) return;                       // somebody was faster
            metrics.counter("judge.task.retries").increment();
            if (queue.giveBack(taskId, limits.maxAttempts())) {
                store.signal(Signals.TASK, "");
            } else {
                // Three runners failed at it. More tries would let one poisonous submission wander through the whole fleet.
                queue.cancelAll(s.id());
                finish(s, Verdict.INTERNAL_ERROR, null, "The judge could not run this submission. It does not count against you.", clock.instant());
            }
        });
    }

    // ---------- administration ----------
    public void correctTest(String slug, int no, String input, String expected) {
        ProblemRow p = store.problem(slug).orElseThrow(() -> Problem.notFound("The problem"));
        TestCase old = store.tests(p.id()).stream().filter(t -> t.no() == no).findFirst().orElseThrow(() -> Problem.notFound("The test"));
        tx.executeWithoutResult(t -> store.putTest(p.id(), no, old.sample(), input == null ? old.inputSha() : store.putBlob(input.getBytes(StandardCharsets.UTF_8)),
                store.putBlob(expected.getBytes(StandardCharsets.UTF_8))));
    }

    /** One transaction for each submission: a rejudge of a big contest must not hold locks for minutes. */
    public int rejudge(String slug) {
        ProblemRow p = store.problem(slug).orElseThrow(() -> Problem.notFound("The problem"));
        int n = 0;
        for (long id : store.finishedOf(p.id())) {
            Boolean started = tx.execute(t -> {
                Submission s = store.lockSubmission(id);
                if (s.verdict() == null) return false;
                queue.cancelAll(id);
                int generation = store.nextGeneration(id);
                queue.addCompile(id, generation, "rejudge", cost(p.id()) / FairShare.REJUDGE, clock.instant());
                if (s.contestId() != null) refreshCell(s.contestId(), s.userId(), s.problemId());
                store.signal(Signals.TASK, "");
                return true;
            });
            if (Boolean.TRUE.equals(started)) n++;
        }
        return n;
    }

    private static Problem stale() { return new Problem(409, "stale-attempt", "This attempt is over: the task was cancelled or belongs to another runner."); }
    private static String cut(String s) { return s == null ? "" : s.length() > 4000 ? s.substring(0, 4000) + "…" : s.replace("\0", ""); }
}
