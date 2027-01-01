package com.jkbootup.judge.runner.agent;

import com.jkbootup.judge.runner.core.Language;
import com.jkbootup.judge.runner.core.Limits;
import com.jkbootup.judge.runner.core.Verdict;
import java.util.List;
import java.util.Map;

/** The JSON that agent and judge-service exchange. */
public final class Messages {
    private Messages() { }

    public enum Kind { COMPILE, RUN }

    public record Test(int no, String input, String expected) { }          // both are content hashes, fetched once and kept
    public record CheckerSpec(String type, double epsilon) { }
    public record Task(long taskId, int attempt, Kind kind, long submissionId, Language language, String source, Map<String, byte[]> files,
                       Limits limits, CheckerSpec checker, List<Test> tests) { }

    public record TestResult(int no, Verdict verdict, long cpuMillis, long wallMillis, long memoryKb, int runs, String detail) { }
    public record Result(int attempt, String runner, Boolean compiled, String message, Map<String, byte[]> files, List<TestResult> tests) { }
    public record Claim(String runner, int waitSeconds) { }
    public record Beat(int attempt, String runner) { }
    public record Release(int attempt, String runner, String reason) { }
}
