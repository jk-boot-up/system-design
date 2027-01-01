package com.jkbootup.judge.runner.agent;

import com.jkbootup.judge.runner.agent.Messages.Kind;
import com.jkbootup.judge.runner.agent.Messages.Result;
import com.jkbootup.judge.runner.agent.Messages.Task;
import com.jkbootup.judge.runner.agent.Messages.Test;
import com.jkbootup.judge.runner.agent.Messages.TestResult;
import com.jkbootup.judge.runner.core.Checker;
import com.jkbootup.judge.runner.core.Classifier;
import com.jkbootup.judge.runner.core.Outcome;
import com.jkbootup.judge.runner.core.RerunPolicy;
import com.jkbootup.judge.runner.core.Verdict;
import com.jkbootup.judge.runner.wire.Wire;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Works one task off: sends the program and the inputs into the sandbox and compares what comes back. The expected answers stay on this side.
 */
final class TaskRunner {
    interface Sandboxes { SandboxClient open() throws IOException; }

    private final String runner;
    private final Sandboxes sandboxes;
    private final BlobCache blobs;

    TaskRunner(String runner, Sandboxes sandboxes, BlobCache blobs) {
        this.runner = runner;
        this.sandboxes = sandboxes;
        this.blobs = blobs;
    }

    /** @return empty when the task was cancelled on the way */
    Optional<Result> work(Task task, BooleanSupplier cancelled) throws IOException, InterruptedException {
        try (SandboxClient sandbox = sandboxes.open()) {
            if (task.kind() == Kind.COMPILE) {
                Wire.Compiled c = sandbox.compile(task.language(), task.source().getBytes(StandardCharsets.UTF_8));
                return Optional.of(new Result(task.attempt(), runner, c.ok(), c.message(), c.files(), List.of()));
            }
            sandbox.load(task.language(), task.files());
            Checker checker = Checker.of(task.checker().type(), task.checker().epsilon());
            List<TestResult> results = new ArrayList<>();
            for (Test test : task.tests()) {
                if (cancelled.getAsBoolean()) return Optional.empty();
                TestResult r = judge(sandbox, task, test, checker);
                results.add(r);
                if (r.verdict() != Verdict.ACCEPTED) break;     // the earliest failing test decides; later ones would only cost time
            }
            return Optional.of(new Result(task.attempt(), runner, null, null, Map.of(), results));
        }
    }

    private TestResult judge(SandboxClient sandbox, Task task, Test test, Checker checker) throws IOException, InterruptedException {
        byte[] input = blobs.get(test.input());
        Outcome best = null, last;
        int runs = 0;
        do {
            last = sandbox.run(task.limits(), input);
            best = RerunPolicy.better(best, last);
            runs++;
        } while (RerunPolicy.again(last, task.limits(), runs));
        byte[] expected = blobs.get(test.expected());
        Verdict v = Classifier.classify(best, task.limits(), output -> checker.matches(expected, output));
        return new TestResult(test.no(), v, best.cpuMillis(), best.wallMillis(), best.memoryKb(), runs, detail(v, best));
    }

    private static String detail(Verdict v, Outcome o) {
        if (v != Verdict.RUNTIME_ERROR) return "";
        String how = o.diedFromSignal() ? "ended by signal " + o.signal() : "exit code " + o.exitCode();
        return o.stderr().isBlank() ? how : how + "\n" + o.stderr().strip();
    }
}
