package com.jkbootup.judge.store;

import com.jkbootup.judge.core.Language;
import com.jkbootup.judge.core.Verdict;
import java.time.Instant;

/** Rows as the services use them. */
public final class Rows {
    private Rows() { }

    public record ProblemRow(long id, String slug, String title, String statement, int cpuMillis, int memoryMb, String checker, double epsilon) { }
    public record TestCase(int no, boolean sample, String inputSha, String expectedSha) { }
    public record Submission(long id, String userId, long problemId, Long contestId, Language language, String source, int generation, String state, Verdict verdict,
                             Integer failedTest, Long cpuMillis, Long memoryKb, String message, Instant submittedAt, Instant finishedAt) { }
    public record Contest(long id, String name, Instant startsAt, Instant endsAt, Instant freezeAt, int penaltyMinutes, boolean revealed) { }
    public record Task(long id, long submissionId, int generation, String kind, int chunk, int firstTest, int lastTest, String state, int attempt, String runner) { }
    public record TestResult(int no, Verdict verdict, long cpuMillis, long wallMillis, long memoryKb, int runs, String detail) { }
    public record QueueState(long queued, long running, double oldestSeconds, double secondsPerTask, long runners) { }
}
