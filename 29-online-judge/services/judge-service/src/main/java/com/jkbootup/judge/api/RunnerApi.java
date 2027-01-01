package com.jkbootup.judge.api;

import com.jkbootup.judge.core.Language;
import com.jkbootup.judge.service.JudgeService;
import com.jkbootup.judge.service.JudgeService.Report;
import com.jkbootup.judge.service.JudgeService.Work;
import com.jkbootup.judge.service.Problem;
import com.jkbootup.judge.store.JudgeStore;
import com.jkbootup.judge.store.Rows.TestResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What the agents call. Guarded by the runner token (see Security). */
@RestController
@RequestMapping("/internal/v1")
class RunnerApi {
    record ClaimRequest(@NotBlank @Size(max = 100) String runner, @Min(0) @Max(20) int waitSeconds) { }
    record Beat(int attempt, String runner) { }
    record Release(int attempt, String runner, String reason) { }
    record TestRef(int no, String input, String expected) { }
    record CheckerSpec(String type, double epsilon) { }
    record TaskView(long taskId, int attempt, String kind, long submissionId, Language language, String source, Map<String, byte[]> files, Language.Limits limits, CheckerSpec checker,
                    List<TestRef> tests) { }
    record ResultRequest(int attempt, String runner, Boolean compiled, String message, Map<String, byte[]> files, List<TestResult> tests) { }

    private final JudgeService judge;
    private final JudgeStore store;

    RunnerApi(JudgeService judge, JudgeStore store) {
        this.judge = judge;
        this.store = store;
    }

    @PostMapping("/tasks/claim")
    ResponseEntity<TaskView> claim(@Valid @RequestBody ClaimRequest r) throws InterruptedException {
        return judge.claim(r.runner(), Duration.ofSeconds(r.waitSeconds())).map(w -> ResponseEntity.ok(view(w))).orElseGet(() -> ResponseEntity.noContent().build());
    }

    private static TaskView view(Work w) {
        boolean compile = w.task().kind().equals("COMPILE");
        var p = w.problem();
        return new TaskView(w.task().id(), w.task().attempt(), w.task().kind(), w.submission().id(), w.submission().language(), compile ? w.submission().source() : null, w.files(),
                w.submission().language().limits(p.cpuMillis(), p.memoryMb()), new CheckerSpec(p.checker(), p.epsilon()),
                w.tests().stream().map(t -> new TestRef(t.no(), t.inputSha(), t.expectedSha())).toList());
    }

    @PostMapping("/tasks/{id}/heartbeat")
    ResponseEntity<Void> beat(@PathVariable long id, @RequestBody Beat b) {
        judge.heartbeat(id, b.attempt());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/tasks/{id}/result")
    ResponseEntity<Void> result(@PathVariable long id, @RequestBody ResultRequest r) {
        judge.result(id, new Report(r.attempt(), r.compiled(), r.message(), r.files() == null ? Map.of() : r.files(), r.tests() == null ? List.of() : r.tests()));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/tasks/{id}/release")
    ResponseEntity<Void> release(@PathVariable long id, @RequestBody Release r) {
        judge.release(id, r.attempt(), r.reason());
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/blobs/{sha}", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<byte[]> blob(@PathVariable String sha) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofDays(365)).immutable()).body(store.blob(sha).orElseThrow(() -> Problem.notFound("The blob")));
    }
}
