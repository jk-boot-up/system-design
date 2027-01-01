package com.jkbootup.judge.api;

import com.jkbootup.judge.JudgeProperties;
import com.jkbootup.judge.api.Security.Caller;
import com.jkbootup.judge.core.Fingerprints.Pair;
import com.jkbootup.judge.core.Language;
import com.jkbootup.judge.core.Scoreboard.Row;
import com.jkbootup.judge.core.TestPlan;
import com.jkbootup.judge.core.Tokens;
import com.jkbootup.judge.core.Verdict;
import com.jkbootup.judge.service.ContestService;
import com.jkbootup.judge.service.Housekeeping;
import com.jkbootup.judge.service.JudgeService;
import com.jkbootup.judge.service.Problem;
import com.jkbootup.judge.store.JudgeStore;
import com.jkbootup.judge.store.Rows.ProblemRow;
import com.jkbootup.judge.store.Rows.QueueState;
import com.jkbootup.judge.store.Rows.Submission;
import com.jkbootup.judge.store.Rows.TestCase;
import com.jkbootup.judge.store.Rows.TestResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What people and their browsers call. */
@RestController
@RequestMapping("/api/v1")
class PublicApi {
    record TokenRequest(@NotNull @Pattern(regexp = "[a-zA-Z0-9_-]{1,40}") String userId) { }
    record Sample(int no, String input, String output) { }
    record ProblemView(String slug, String title, String statement, int tests, Map<Language, Language.Limits> limits, List<Sample> samples) { }
    record SubmitRequest(@NotBlank String problem, @NotNull Language language, @NotBlank String source, Long contestId) { }
    record TestView(int no, Verdict verdict, long cpuMillis, long wallMillis, long memoryKb, int runs, String detail) { }
    record SubmissionView(long id, String problem, Long contestId, Language language, String state, Verdict verdict, Integer failedTest, int testsPassed, int tests, Long cpuMillis,
                          Long memoryKb, String message, int generation, Instant submittedAt, Instant finishedAt, List<TestView> results) { }
    record ContestRequest(@NotBlank @Size(max = 100) String name, @NotNull Instant startsAt, @NotNull Instant endsAt, Instant freezeAt, @Min(0) @Max(120) Integer penaltyMinutes,
                          @NotEmpty @Size(max = 26) List<String> problems) { }
    record BoardView(long contestId, String name, boolean frozen, List<String> problems, List<Row> rows) { }
    record TestCorrection(String input, @NotNull String expected) { }
    record QueueView(QueueState queue, int desiredRunners) { }

    private final JudgeService judge;
    private final ContestService contests;
    private final JudgeStore store;
    private final Housekeeping housekeeping;
    private final Tokens tokens;
    private final JudgeProperties properties;
    private final Clock clock;

    PublicApi(JudgeService judge, ContestService contests, JudgeStore store, Housekeeping housekeeping, Tokens tokens, JudgeProperties properties, Clock clock) {
        this.judge = judge;
        this.contests = contests;
        this.store = store;
        this.housekeeping = housekeeping;
        this.tokens = tokens;
        this.properties = properties;
        this.clock = clock;
    }

    /** Local stand-in for a login service. Switched off unless JUDGE_DEV_TOKENS is true. */
    @PostMapping("/dev/token")
    Map<String, String> token(@Valid @RequestBody TokenRequest r) {
        if (!properties.devTokens()) throw Problem.notFound("The page");
        return Map.of("token", tokens.issue(r.userId()));
    }

    @GetMapping("/problems")
    List<Map<String, String>> problems() { return store.problems().stream().map(p -> Map.of("slug", p.slug(), "title", p.title())).toList(); }

    @GetMapping("/problems/{slug}")
    ProblemView problem(@PathVariable String slug) {
        ProblemRow p = store.problem(slug).orElseThrow(() -> Problem.notFound("The problem"));
        List<TestCase> tests = store.tests(p.id());
        Map<Language, Language.Limits> limits = List.of(Language.values()).stream().collect(Collectors.toMap(l -> l, l -> l.limits(p.cpuMillis(), p.memoryMb())));
        return new ProblemView(p.slug(), p.title(), p.statement(), tests.size(), limits,
                tests.stream().filter(TestCase::sample).map(t -> new Sample(t.no(), text(t.inputSha()), text(t.expectedSha()))).toList());
    }

    private String text(String sha) { return new String(store.blob(sha).orElseThrow(), StandardCharsets.UTF_8); }

    /** 202: accepted for judging. The same key and source again answers 200 with the submission that already exists. */
    @PostMapping("/submissions")
    ResponseEntity<SubmissionView> submit(Caller who, @RequestHeader("Idempotency-Key") @Size(min = 1, max = 80) String key, @Valid @RequestBody SubmitRequest r) {
        var a = judge.submit(who.user(), r.problem(), r.contestId(), r.language(), r.source(), key);
        URI at = URI.create("/api/v1/submissions/" + a.submission().id());
        return ResponseEntity.status(a.created() ? 202 : 200).location(at).body(view(a.submission()));
    }

    /** With {@code wait}, the answer comes when the verdict is there, or after that many seconds. */
    @GetMapping("/submissions/{id}")
    SubmissionView submission(Caller who, @PathVariable long id, @RequestParam(defaultValue = "0") @Min(0) @Max(20) int wait) throws InterruptedException {
        Submission s = store.submission(id).filter(x -> x.userId().equals(who.user()) || who.admin()).orElseThrow(() -> Problem.notFound("The submission"));
        return view(wait == 0 || s.verdict() != null ? s : judge.await(id, Duration.ofSeconds(wait)));
    }

    @GetMapping("/submissions")
    List<SubmissionView> mine(Caller who) { return store.ofUser(who.user(), 20).stream().map(this::view).toList(); }

    /** The error output is shown for sample tests only: a program could print a hidden input there and so carry it out. */
    private SubmissionView view(Submission s) {
        List<TestCase> tests = store.tests(s.problemId());
        Map<Integer, Boolean> sample = tests.stream().collect(Collectors.toMap(TestCase::no, TestCase::sample));
        List<TestResult> results = store.results(s.id(), s.generation());
        return new SubmissionView(s.id(), store.problem(s.problemId()).slug(), s.contestId(), s.language(), s.state(), s.verdict(), s.failedTest(),
                (int) results.stream().filter(r -> r.verdict() == Verdict.ACCEPTED).count(), tests.size(), s.cpuMillis(), s.memoryKb(), s.message(), s.generation(), s.submittedAt(), s.finishedAt(),
                results.stream().map(r -> new TestView(r.no(), r.verdict(), r.cpuMillis(), r.wallMillis(), r.memoryKb(), r.runs(), sample.getOrDefault(r.no(), false) ? r.detail() : null)).toList());
    }

    // ---------- contests ----------
    @PostMapping("/contests")
    ResponseEntity<Map<String, Long>> create(Caller who, @Valid @RequestBody ContestRequest r) {
        Security.requireAdmin(who);
        long id = contests.create(r.name(), r.startsAt(), r.endsAt(), r.freezeAt() == null ? r.endsAt() : r.freezeAt(), r.penaltyMinutes() == null ? 20 : r.penaltyMinutes(), r.problems());
        return ResponseEntity.created(URI.create("/api/v1/contests/" + id + "/scoreboard")).body(Map.of("id", id));
    }

    @PutMapping("/contests/{id}/registration")
    ResponseEntity<Void> register(Caller who, @PathVariable long id) {
        contests.register(id, who.user());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/contests/{id}/scoreboard")
    BoardView board(@PathVariable long id) { return board(contests.board(id, false)); }

    @GetMapping("/admin/contests/{id}/scoreboard")
    BoardView realBoard(Caller who, @PathVariable long id) {
        Security.requireAdmin(who);
        return board(contests.board(id, true));
    }

    @DeleteMapping("/admin/contests/{id}/freeze")
    BoardView reveal(Caller who, @PathVariable long id) {
        Security.requireAdmin(who);
        contests.reveal(id);
        return board(contests.board(id, false));
    }

    private static BoardView board(ContestService.Board b) { return new BoardView(b.contest().id(), b.contest().name(), b.frozen(), b.problems(), b.rows()); }

    @GetMapping("/admin/contests/{id}/similarity")
    Map<String, List<Pair>> similarity(Caller who, @PathVariable long id, @RequestParam(defaultValue = "0.6") double threshold) {
        Security.requireAdmin(who);
        return contests.similar(id, threshold);
    }

    // ---------- administration ----------
    @PutMapping("/admin/problems/{slug}/tests/{no}")
    ResponseEntity<Void> correct(Caller who, @PathVariable String slug, @PathVariable int no, @Valid @RequestBody TestCorrection r) {
        Security.requireAdmin(who);
        judge.correctTest(slug, no, r.input(), r.expected());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/admin/problems/{slug}/rejudge")
    ResponseEntity<Map<String, Integer>> rejudge(Caller who, @PathVariable String slug) {
        Security.requireAdmin(who);
        return ResponseEntity.accepted().body(Map.of("submissions", judge.rejudge(slug)));
    }

    @GetMapping("/admin/queue")
    QueueView queue(Caller who) {
        Security.requireAdmin(who);
        QueueState s = housekeeping.now();
        return new QueueView(s, housekeeping.desired(s));
    }
}
