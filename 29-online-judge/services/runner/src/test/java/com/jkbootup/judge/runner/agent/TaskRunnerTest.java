package com.jkbootup.judge.runner.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.judge.runner.agent.Messages.CheckerSpec;
import com.jkbootup.judge.runner.agent.Messages.Kind;
import com.jkbootup.judge.runner.agent.Messages.Result;
import com.jkbootup.judge.runner.agent.Messages.Task;
import com.jkbootup.judge.runner.core.Language;
import com.jkbootup.judge.runner.core.Limits;
import com.jkbootup.judge.runner.core.Outcome;
import com.jkbootup.judge.runner.core.Stop;
import com.jkbootup.judge.runner.core.Verdict;
import com.jkbootup.judge.runner.wire.Wire.Compiled;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class TaskRunnerTest {
    final Map<String, byte[]> store = new HashMap<>();
    final Deque<Outcome> script = new ArrayDeque<>();
    final List<String> sent = new ArrayList<>();
    final AtomicInteger closed = new AtomicInteger();

    class FakeSandbox extends SandboxClient {
        FakeSandbox() { super(null); }
        @Override public Compiled compile(Language l, byte[] source) { return new Compiled(false, "line 1: missing ;", 700, Map.of()); }
        @Override public void load(Language l, Map<String, byte[]> files) { }
        @Override public Outcome run(Limits limits, byte[] input) throws IOException {
            sent.add(new String(input));
            Outcome o = script.poll();
            if (o == null) throw new IOException("the sandbox is gone");
            return o;
        }
        @Override public void close() { closed.incrementAndGet(); }
    }

    String blob(String text) {
        String hash = BlobCache.sha256(text.getBytes());
        store.put(hash, text.getBytes());
        return hash;
    }

    TaskRunner runner() { return new TaskRunner("r1", FakeSandbox::new, new BlobCache(1000, store::get)); }

    Task task(String... inputAndExpected) {
        List<Messages.Test> tests = new ArrayList<>();
        for (int i = 0; i < inputAndExpected.length; i += 2) tests.add(new Messages.Test(i / 2 + 1, blob(inputAndExpected[i]), blob(inputAndExpected[i + 1])));
        return new Task(7, 2, Kind.RUN, 1, Language.PYTHON, null, Map.of("main.py", new byte[0]), new Limits(1000, 5000, 64, 1000, 8), new CheckerSpec("TOKENS", 0), tests);
    }

    static Outcome ended(long cpu, String output) { return new Outcome(Stop.NONE, 0, cpu, cpu, 100, 1, output.getBytes(), ""); }

    @Test void theAnswersNeverEnterTheSandbox() throws Exception {
        script.add(ended(10, "secret-answer"));
        Result r = runner().work(task("question", "secret-answer"), () -> false).orElseThrow();
        assertThat(r.tests()).singleElement().extracting(Messages.TestResult::verdict).isEqualTo(Verdict.ACCEPTED);
        assertThat(sent).containsExactly("question");
        assertThat(r.attempt()).isEqualTo(2);
    }

    @Test void theFirstFailingTestEndsTheTask() throws Exception {
        script.addAll(List.of(ended(10, "1"), ended(10, "wrong"), ended(10, "3")));
        Result r = runner().work(task("a", "1", "b", "2", "c", "3"), () -> false).orElseThrow();
        assertThat(r.tests()).extracting(Messages.TestResult::verdict).containsExactly(Verdict.ACCEPTED, Verdict.WRONG_ANSWER);
        assertThat(sent).containsExactly("a", "b");
        assertThat(closed).hasValue(1);
    }

    @Test void aRunJustOverTheLimitIsRepeatedAndTheBestTimeCounts() throws Exception {
        script.addAll(List.of(ended(1120, "1"), ended(940, "1")));
        var t = runner().work(task("a", "1"), () -> false).orElseThrow().tests().getFirst();
        assertThat(t.verdict()).isEqualTo(Verdict.ACCEPTED);
        assertThat(t.runs()).isEqualTo(2);
        assertThat(t.cpuMillis()).isEqualTo(940);
    }

    @Test void aCancelledTaskStopsBetweenTests() throws Exception {
        script.add(ended(10, "1"));
        assertThat(runner().work(task("a", "1", "b", "2"), () -> !sent.isEmpty())).isEmpty();
        assertThat(sent).containsExactly("a");
        assertThat(closed).hasValue(1);
    }

    @Test void aLostSandboxIsAnErrorOfTheJudgeAndNotAVerdict() {
        assertThatThrownBy(() -> runner().work(task("a", "1"), () -> false)).isInstanceOf(IOException.class);
        assertThat(closed).hasValue(1);
    }

    @Test void aCompileErrorIsAResult() throws Exception {
        Task compile = new Task(1, 1, Kind.COMPILE, 1, Language.JAVA, "class", null, null, null, null);
        Result r = runner().work(compile, () -> false).orElseThrow();
        assertThat(r.compiled()).isFalse();
        assertThat(r.message()).contains("missing ;");
    }

    @Test void theCacheStaysWithinItsBytesAndFetchesOnce() throws Exception {
        AtomicInteger fetched = new AtomicInteger();
        BlobCache cache = new BlobCache(10, h -> { fetched.incrementAndGet(); return store.get(h); });
        String a = blob("aaaa"), b = blob("bbbb"), c = blob("cccc");
        cache.get(a); cache.get(b); cache.get(a);
        assertThat(fetched).hasValue(2);
        cache.get(c);                                           // pushes out b, the one not used for longest
        cache.get(a);
        assertThat(fetched).hasValue(3);
        cache.get(b);
        assertThat(fetched).hasValue(4);
        assertThat(cache.bytes()).isLessThanOrEqualTo(10);
    }

    @Test void damagedTestDataIsRefused() {
        BlobCache cache = new BlobCache(10, h -> "damaged".getBytes());
        assertThatThrownBy(() -> cache.get(blob("x"))).isInstanceOf(IOException.class).hasMessageContaining("damaged");
        assertThat(cache.bytes()).isZero();
    }
}
