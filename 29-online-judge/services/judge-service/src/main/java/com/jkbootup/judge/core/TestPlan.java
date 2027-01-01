package com.jkbootup.judge.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Splits the test cases of a submission over several runners, and decides when enough of them have answered. */
public final class TestPlan {
    public record Chunk(int no, int first, int last) {
        public int size() { return last - first + 1; }
    }
    public enum State { OPEN, DONE, CANCELLED }
    public record Progress(Chunk chunk, State state) { }
    /** @param failedTest null when accepted */
    public record Decision(Verdict verdict, Integer failedTest) { }

    private TestPlan() { }

    public static List<Chunk> split(int tests, int perTask) {
        if (tests < 1 || perTask < 1) throw new IllegalArgumentException("a problem needs tests");
        List<Chunk> chunks = new ArrayList<>();
        for (int first = 1; first <= tests; first += perTask) chunks.add(new Chunk(chunks.size(), first, Math.min(tests, first + perTask - 1)));
        return chunks;
    }

    /**
     * The verdict is that of the lowest failing test, whichever runner was faster. So a failure in test 7 is not final while tests 1 to 5 are still
     * running; but everything above 7 is pointless from that moment.
     *
     * @param failures failing tests known so far
     * @return empty while an open chunk could still change the answer
     */
    public static Optional<Decision> decide(List<Progress> progress, Map<Integer, Verdict> failures) {
        Integer lowest = failures.keySet().stream().min(Integer::compare).orElse(null);
        for (Progress p : progress) {
            boolean matters = lowest == null || p.chunk().first() < lowest;
            if (matters && p.state() != State.DONE) return Optional.empty();
        }
        return Optional.of(lowest == null ? new Decision(Verdict.ACCEPTED, null) : new Decision(failures.get(lowest), lowest));
    }
}
