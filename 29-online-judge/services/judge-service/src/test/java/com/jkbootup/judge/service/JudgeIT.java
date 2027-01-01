package com.jkbootup.judge.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.judge.core.Language;
import com.jkbootup.judge.core.Tokens;
import com.jkbootup.judge.core.Verdict;
import com.jkbootup.judge.service.JudgeService.Report;
import com.jkbootup.judge.service.JudgeService.Work;
import com.jkbootup.judge.store.JudgeStore;
import com.jkbootup.judge.store.QueueStore;
import com.jkbootup.judge.store.Rows.Submission;
import com.jkbootup.judge.store.Rows.TestResult;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The whole service on a real PostgreSQL; the tests play the runners. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@Timeout(60)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"judge.token-secret=0123456789abcdef0123456789abcdef", "judge.runner-token=runner-runner-runner-runner-runner",
        "judge.dev-tokens=true", "judge.sweep-interval=1h", "judge.max-pending-per-user=30"})
class JudgeIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");
    static { POSTGRES.start(); }

    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    static final class MovingClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-06-01T10:00:00Z"));
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId z) { return this; }
        public Instant instant() { return now.get(); }
        void pass(Duration d) { now.updateAndGet(i -> i.plus(d)); }
    }

    @TestConfiguration static class Clocks { @Bean @Primary MovingClock movingClock() { return new MovingClock(); } }

    @Autowired JudgeService judge;
    @Autowired ContestService contests;
    @Autowired JudgeStore store;
    @Autowired QueueStore queue;
    @Autowired Tokens tokens;
    @Autowired MovingClock clock;
    @Autowired JdbcClient db;
    @Value("${local.server.port}") int port;

    @BeforeEach void empty() {
        db.sql("truncate run_task, artifact, test_result, fingerprint, scoreboard_cell, participant, contest_problem, submission, contest, fair_flow restart identity cascade").update();
        db.sql("update fair_clock set now = 0").update();
    }

    // ---------- playing a runner ----------
    Submission submit(String user) { return submit(user, "tide-marks", null, "source of " + user + UUID.randomUUID()); }
    Submission submit(String user, String problem, Long contest, String source) { return judge.submit(user, problem, contest, Language.PYTHON, source, UUID.randomUUID().toString()).submission(); }
    Work claim(String runner) throws InterruptedException { return judge.claim(runner, Duration.ZERO).orElseThrow(); }
    void compiled(Work w) { judge.result(w.task().id(), new Report(w.task().attempt(), true, "", Map.of("main.py", new byte[] {1}), List.of())); }

    static Report passed(Work w) { return failedAt(w, -1, null); }
    static Report failedAt(Work w, int no, Verdict v) {
        List<TestResult> r = new ArrayList<>();
        for (int t = w.task().firstTest(); t <= w.task().lastTest(); t++) {
            r.add(new TestResult(t, t == no ? v : Verdict.ACCEPTED, 100 + t, 200, 9000, 1, "secret of test " + t));
            if (t == no) break;
        }
        return new Report(w.task().attempt(), null, null, Map.of(), r);
    }

    void drain(String runner, Verdict onFirstTest) throws InterruptedException {
        for (var w = judge.claim(runner, Duration.ZERO); w.isPresent(); w = judge.claim(runner, Duration.ZERO)) {
            if (w.get().task().kind().equals("COMPILE")) compiled(w.get());
            else judge.result(w.get().task().id(), onFirstTest == Verdict.ACCEPTED ? passed(w.get()) : failedAt(w.get(), 1, onFirstTest));
        }
    }

    Submission now(Submission s) { return store.submission(s.id()).orElseThrow(); }

    // ---------- main path ----------
    @Test void compiledThenFannedOutThenOneVerdict() throws Exception {
        Submission s = submit("ana");
        Work compile = claim("r1");
        assertThat(compile.task().kind()).isEqualTo("COMPILE");
        assertThat(now(s).state()).isEqualTo("COMPILING");
        compiled(compile);
        Work a = claim("r1"), b = claim("r2");
        assertThat(List.of(a.task().firstTest(), a.task().lastTest(), b.task().firstTest(), b.task().lastTest())).containsExactly(1, 5, 6, 10);
        assertThat(a.files()).containsKey("main.py");
        judge.result(b.task().id(), passed(b));
        assertThat(now(s).verdict()).isNull();
        judge.result(a.task().id(), passed(a));
        assertThat(now(s).verdict()).isEqualTo(Verdict.ACCEPTED);
        assertThat(now(s).cpuMillis()).isEqualTo(110);
        assertThat(store.artifact(s.id(), 1)).isEmpty();
    }

    @Test void theLowestFailingTestDecidesAndLaterWorkIsCancelled() throws Exception {
        Submission s = submit("ana");
        compiled(claim("r1"));
        Work low = claim("r1"), high = claim("r2");
        judge.result(high.task().id(), failedAt(high, 7, Verdict.WRONG_ANSWER));
        assertThat(now(s).verdict()).isNull();
        judge.result(low.task().id(), failedAt(low, 3, Verdict.TIME_LIMIT));
        assertThat(now(s)).extracting(Submission::verdict, Submission::failedTest).containsExactly(Verdict.TIME_LIMIT, 3);
    }

    @Test void aRunnerIsToldThatItsWorkBecamePointless() throws Exception {
        submit("ana");
        compiled(claim("r1"));
        Work low = claim("r1"), high = claim("r2");
        judge.heartbeat(high.task().id(), high.task().attempt());
        judge.result(low.task().id(), failedAt(low, 1, Verdict.WRONG_ANSWER));
        assertThatThrownBy(() -> judge.heartbeat(high.task().id(), high.task().attempt())).isInstanceOf(Problem.class).hasMessageContaining("over");
        assertThatThrownBy(() -> judge.result(high.task().id(), passed(high))).isInstanceOf(Problem.class);
    }

    @Test void aCompileErrorEndsTheSubmission() throws Exception {
        Submission s = submit("ana");
        Work w = claim("r1");
        judge.result(w.task().id(), new Report(w.task().attempt(), false, "line 1: what is this", Map.of(), List.of()));
        assertThat(now(s)).extracting(Submission::verdict, Submission::message).containsExactly(Verdict.COMPILE_ERROR, "line 1: what is this");
        assertThat(judge.claim("r1", Duration.ZERO)).isEmpty();
    }

    // ---------- failures ----------
    @Test void aSilentRunnerLosesItsTaskAndItsLateResultIsRefused() throws Exception {
        Submission s = submit("ana");
        Work dead = claim("dead");
        clock.pass(Duration.ofSeconds(14));
        assertThat(judge.sweep()).isZero();
        clock.pass(Duration.ofSeconds(2));
        assertThat(judge.sweep()).isEqualTo(1);
        Work second = claim("alive");
        assertThat(second.task().id()).isEqualTo(dead.task().id());
        assertThat(second.task().attempt()).isEqualTo(2);
        assertThatThrownBy(() -> judge.result(dead.task().id(), new Report(1, false, "late nonsense", Map.of(), List.of()))).isInstanceOf(Problem.class);
        compiled(second);
        assertThat(now(s).state()).isEqualTo("RUNNING");
    }

    @Test void aHeartbeatKeepsTheLease() throws Exception {
        submit("ana");
        Work w = claim("slow");
        for (int i = 0; i < 5; i++) {
            clock.pass(Duration.ofSeconds(10));
            judge.heartbeat(w.task().id(), w.task().attempt());
            assertThat(judge.sweep()).isZero();
        }
    }

    @Test void theSameResultTwiceCountsOnce() throws Exception {
        Submission s = submit("ana");
        Work w = claim("r1");
        compiled(w);
        compiled(w);
        assertThat(queue.ofGeneration(s.id(), 1)).hasSize(3);
        drain("r1", Verdict.ACCEPTED);
        assertThat(now(s).verdict()).isEqualTo(Verdict.ACCEPTED);
    }

    @Test void afterThreeLostRunnersTheJudgeTakesTheBlame() throws Exception {
        Submission s = submit("ana");
        for (int i = 1; i <= 3; i++) {
            Work w = claim("r" + i);
            assertThat(w.task().attempt()).isEqualTo(i);
            judge.release(w.task().id(), i, "the sandbox is gone");
        }
        assertThat(judge.claim("r4", Duration.ZERO)).isEmpty();
        assertThat(now(s).verdict()).isEqualTo(Verdict.INTERNAL_ERROR);
    }

    @Test void anIncompleteResultIsRefusedAndChangesNothing() throws Exception {
        Submission s = submit("ana");
        compiled(claim("r1"));
        Work w = claim("r1");
        assertThatThrownBy(() -> judge.result(w.task().id(), new Report(1, null, null, Map.of(), List.of()))).isInstanceOf(Problem.class).hasMessageContaining("missing");
        assertThat(queue.find(w.task().id()).orElseThrow().state()).isEqualTo("LEASED");
        assertThat(store.results(s.id(), 1)).isEmpty();
    }

    // ---------- concurrency ----------
    @Test void manyRunnersNeverGetTheSameTask() throws Exception {
        for (int i = 0; i < 60; i++) submit("user" + i);
        Set<Long> seen = ConcurrentHashMap.newKeySet();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<Integer>> runners = IntStream.range(0, 12).<Callable<Integer>>mapToObj(r -> () -> {
                int n = 0;
                for (var w = judge.claim("r" + r, Duration.ZERO); w.isPresent(); w = judge.claim("r" + r, Duration.ZERO), n++) assertThat(seen.add(w.get().task().id())).isTrue();
                return n;
            }).toList();
            int total = 0;
            for (var f : pool.invokeAll(runners)) total += f.get();
            assertThat(total).isEqualTo(60);
        }
    }

    @Test void chunksThatEndTogetherGiveExactlyOneVerdict() throws Exception {
        for (int round = 0; round < 15; round++) {
            Submission s = submit("ana");
            compiled(claim("r"));
            Work a = claim("a"), b = claim("b");
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                for (var f : pool.invokeAll(List.<Callable<Object>>of(() -> { judge.result(a.task().id(), passed(a)); return 0; }, () -> { judge.result(b.task().id(), passed(b)); return 0; }))) f.get();
            }
            assertThat(now(s).verdict()).isEqualTo(Verdict.ACCEPTED);
        }
    }

    @Test void aNewcomerOvertakesABacklog() throws Exception {
        for (int i = 0; i < 25; i++) submit("greedy");
        for (int i = 0; i < 3; i++) claim("r");
        Submission one = submit("newcomer");
        List<Long> next = List.of(claim("r").submission().id(), claim("r").submission().id());
        assertThat(next).contains(one.id());
    }

    @Test void aStartedProgramIsFinishedBeforeTheSamePersonsNextOne() throws Exception {
        Submission first = submit("ana"), second = submit("ana");
        compiled(claim("r"));
        assertThat(List.of(claim("r").submission().id(), claim("r").submission().id(), claim("r").submission().id())).containsExactly(first.id(), first.id(), second.id());
    }

    @Test void theSameKeyMakesOneSubmissionEvenAtTheSameMoment() throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<Long> once = () -> judge.submit("ana", "tide-marks", null, Language.JAVA, "same", "key-1").submission().id();
            Set<Long> ids = ConcurrentHashMap.newKeySet();
            for (var f : pool.invokeAll(java.util.Collections.nCopies(8, once))) ids.add(f.get());
            assertThat(ids).hasSize(1);
        }
        assertThat(db.sql("select count(*) from run_task").query(Integer.class).single()).isEqualTo(1);
        assertThatThrownBy(() -> judge.submit("ana", "tide-marks", null, Language.JAVA, "different", "key-1")).isInstanceOf(Problem.class).hasMessageContaining("different submission");
    }

    @Test void waitingEndsWithTheVerdict() throws Exception {
        Submission s = submit("ana");
        var waiting = Executors.newSingleThreadExecutor().submit(() -> { long t = System.nanoTime(); Submission x = judge.await(s.id(), Duration.ofSeconds(15)); return Map.entry(x, (System.nanoTime() - t) / 1_000_000); });
        Thread.sleep(300);
        drain("r1", Verdict.ACCEPTED);
        assertThat(waiting.get().getKey().verdict()).isEqualTo(Verdict.ACCEPTED);
        assertThat(waiting.get().getValue()).isLessThan(5000);
    }

    // ---------- contests ----------
    long contest(String... people) {
        Instant t = clock.instant();
        long id = contests.create("Harbour cup", t, t.plus(Duration.ofHours(2)), t.plus(Duration.ofMinutes(90)), 20, List.of("tide-marks", "calm-voyage"));
        for (String p : people) contests.register(id, p);
        return id;
    }

    @Test void theBoardFreezesAndIsRevealed() throws Exception {
        long c = contest("ana", "ben");
        clock.pass(Duration.ofMinutes(10));
        submit("ana", "tide-marks", c, "wrong one");
        drain("r", Verdict.WRONG_ANSWER);
        clock.pass(Duration.ofMinutes(20));
        submit("ana", "tide-marks", c, "right one");
        drain("r", Verdict.ACCEPTED);
        assertThat(contests.board(c, true).rows().getFirst()).satisfies(r -> { assertThat(r.user()).isEqualTo("ana"); assertThat(r.penalty()).isEqualTo(50); });
        clock.pass(Duration.ofMinutes(65));
        submit("ben", "tide-marks", c, "late but right");
        submit("ben", "calm-voyage", c, "late but right too");
        drain("r", Verdict.ACCEPTED);
        assertThat(contests.board(c, true).rows().getFirst().user()).isEqualTo("ben");
        var shown = contests.board(c, false);
        assertThat(shown.frozen()).isTrue();
        assertThat(shown.rows().getFirst().user()).isEqualTo("ana");
        assertThat(shown.rows().getLast().cells().get("A").pending()).isEqualTo(1);
        assertThatThrownBy(() -> contests.reveal(c)).isInstanceOf(Problem.class);
        clock.pass(Duration.ofHours(1));
        contests.reveal(c);
        assertThat(contests.board(c, false).rows().getFirst().user()).isEqualTo("ben");
    }

    @Test void onlyRegisteredPeopleDuringTheContest() {
        long c = contest("ana");
        assertThatThrownBy(() -> submit("eve", "tide-marks", c, "x")).isInstanceOf(Problem.class).hasMessageContaining("Register");
        assertThatThrownBy(() -> submit("ana", "seed-mixture", c, "x")).isInstanceOf(Problem.class).hasMessageContaining("not part");
        clock.pass(Duration.ofHours(3));
        assertThatThrownBy(() -> submit("ana", "tide-marks", c, "x")).isInstanceOf(Problem.class).hasMessageContaining("runs from");
    }

    @Test void aCorrectedTestAndARejudgeRepairTheBoard() throws Exception {
        long c = contest("ana");
        submit("ana", "tide-marks", c, "right, but the test is wrong");
        drain("r", Verdict.WRONG_ANSWER);
        assertThat(contests.board(c, true).rows().getFirst().solved()).isZero();
        String before = store.tests(store.problem("tide-marks").orElseThrow().id()).getFirst().expectedSha();
        judge.correctTest("tide-marks", 1, null, "3 5\n\n");
        assertThat(store.tests(store.problem("tide-marks").orElseThrow().id()).getFirst().expectedSha()).isNotEqualTo(before);
        assertThat(judge.rejudge("tide-marks")).isEqualTo(1);
        drain("r", Verdict.ACCEPTED);
        assertThat(contests.board(c, true).rows().getFirst()).satisfies(r -> { assertThat(r.solved()).isEqualTo(1); assertThat(r.penalty()).isZero(); });
        judge.correctTest("tide-marks", 1, null, "3 5\n");
    }

    @Test void aCopyIsReported() throws Exception {
        long c = contest("ana", "ben");
        String source = "n = int(input())\nv = list(map(int, input().split()))\ntop = None\nlines = 0\nlast = 0\nfor i in range(n):\n    if top is None or v[i] > top:\n        top = v[i]\n        lines += 1\n        last = i + 1\nprint(lines, last)\n";
        submit("ana", "tide-marks", c, source);
        submit("ben", "tide-marks", c, "# all mine\n" + source.replace("top", "best").replace("lines", "count"));
        drain("r", Verdict.ACCEPTED);
        assertThat(contests.similar(c, 0.8).get("A")).singleElement().satisfies(p -> assertThat(p.similarity()).isEqualTo(1.0));
    }

    // ---------- HTTP ----------
    HttpResponse<String> http(String method, String path, String token, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json").header("Idempotency-Key", "k" + body.hashCode())
                .method(method, HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        try (HttpClient c = HttpClient.newHttpClient()) { return c.send(b.build(), HttpResponse.BodyHandlers.ofString()); }
    }

    @Test void theTwoWorldsAreSeparate() throws Exception {
        String ana = tokens.issue("ana");
        assertThat(http("POST", "/internal/v1/tasks/claim", ana, "{\"runner\":\"x\",\"waitSeconds\":0}").statusCode()).isEqualTo(401);
        assertThat(http("POST", "/internal/v1/tasks/claim", "runner-runner-runner-runner-runner", "{\"runner\":\"x\",\"waitSeconds\":0}").statusCode()).isEqualTo(204);
        assertThat(http("GET", "/api/v1/submissions", "runner-runner-runner-runner-runner", "").statusCode()).isEqualTo(401);
        assertThat(http("GET", "/api/v1/submissions", null, "").statusCode()).isEqualTo(401);
        assertThat(http("GET", "/api/v1/admin/queue", ana, "").statusCode()).isEqualTo(403);
        assertThat(http("GET", "/api/v1/admin/queue", tokens.issue("admin"), "").statusCode()).isEqualTo(200);
    }

    @Test void somebodyElsesSubmissionDoesNotExistAndHiddenOutputStaysHidden() throws Exception {
        String ana = tokens.issue("ana");
        var sent = http("POST", "/api/v1/submissions", ana, "{\"problem\":\"tide-marks\",\"language\":\"PYTHON\",\"source\":\"print(1)\"}");
        assertThat(sent.statusCode()).isEqualTo(202);
        String at = sent.headers().firstValue("Location").orElseThrow();
        drain("r", Verdict.ACCEPTED);
        assertThat(http("GET", at, tokens.issue("ben"), "").statusCode()).isEqualTo(404);
        String mine = http("GET", at + "?wait=5", ana, "").body();
        assertThat(mine).contains("\"verdict\":\"ACCEPTED\"", "secret of test 1\"", "secret of test 2").doesNotContain("secret of test 3", "secret of test 10");
        assertThat(http("POST", "/api/v1/submissions", ana, "{\"problem\":\"tide-marks\",\"language\":\"PYTHON\",\"source\":\"print(1)\"}").statusCode()).isEqualTo(200);
    }

    @Test void refusalsAreProblemDocuments() throws Exception {
        String ana = tokens.issue("ana");
        assertThat(http("GET", "/api/v1/problems/nothing", null, "").body()).contains("urn:online-judge:not-found", "\"status\":404");
        assertThat(http("POST", "/api/v1/submissions", ana, "{\"problem\":\"tide-marks\",\"language\":\"COBOL\",\"source\":\"x\"}").statusCode()).isEqualTo(400);
        var large = http("POST", "/api/v1/submissions", ana, "{\"problem\":\"tide-marks\",\"language\":\"PYTHON\",\"source\":\"" + "x".repeat(65537) + "\"}");
        assertThat(large.statusCode()).isEqualTo(413);
        for (int i = 0; i < 30; i++) submit("eager");
        var refused = http("POST", "/api/v1/submissions", tokens.issue("eager"), "{\"problem\":\"tide-marks\",\"language\":\"PYTHON\",\"source\":\"x\"}");
        assertThat(refused.statusCode()).isEqualTo(429);
        assertThat(refused.headers().firstValue("Retry-After")).contains("2");
    }
}
