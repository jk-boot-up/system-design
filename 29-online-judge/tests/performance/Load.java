import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Load test without any library, started with "java Load.java MODE". See run.sh and results.md.
 *   intake    20 s: 40 people send without a pause; 16 pretended runners claim and answer at once. Measures judge-service and PostgreSQL alone. The real agents must be stopped.
 *   verdicts  60 s: 6 people send real programs and wait for each verdict. Measures the whole system with its two real runners.
 *   noise     the same program again and again; prints processor time and wall time of its slowest test.
 */
public class Load {
    static final String API = System.getenv().getOrDefault("JUDGE", "http://localhost:21980");
    static final String RUNNER = System.getenv().getOrDefault("JUDGE_RUNNER_TOKEN", "local-runner-token-local-runner-token-local");
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).executor(Executors.newVirtualThreadPerTaskExecutor()).build();

    public static void main(String[] args) throws Exception {
        switch (args.length == 0 ? "" : args[0]) {
            case "intake" -> intake();
            case "verdicts" -> verdicts();
            case "noise" -> noise();
            default -> System.out.println("usage: java Load.java intake | verdicts | noise");
        }
    }

    static HttpResponse<String> call(String method, String path, String token, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(API + path)).timeout(Duration.ofSeconds(40)).header("Content-Type", "application/json").header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString());
        return HTTP.send(b.method(method, HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    static String token(String user) throws Exception { return find("\"token\":\"([^\"]+)", call("POST", "/api/v1/dev/token", "", "{\"userId\":\"" + user + "\"}").body()); }
    static String find(String regex, String text) {
        Matcher m = Pattern.compile(regex).matcher(text);
        return m.find() ? m.group(1) : null;
    }
    static String quote(String s) { return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\t", "\\t") + "\""; }
    static String submission(String problem, String language, String source) { return "{\"problem\":\"" + problem + "\",\"language\":\"" + language + "\",\"source\":" + quote(source) + "}"; }
    static String source(String file) throws Exception {
        Path p = Path.of("examples", file);
        return Files.readString(p);
    }

    static void report(String what, List<Long> micros, double seconds) {
        long[] v = micros.stream().mapToLong(Long::longValue).sorted().toArray();
        if (v.length == 0) { System.out.println(what + ": nothing"); return; }
        System.out.printf("%-34s %6d  %8.1f/s  p50 %8.1f ms  p95 %8.1f ms  p99 %8.1f ms  max %8.1f ms%n", what, v.length, v.length / seconds, at(v, .50), at(v, .95), at(v, .99), v[v.length - 1] / 1000.0);
    }
    static double at(long[] v, double q) { return v[(int) Math.min(v.length - 1, Math.ceil(q * v.length) - 1)] / 1000.0; }

    static void intake() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 6), body = submission("tide-marks", "PYTHON", source("tide_marks.py"));
        var accepted = new ConcurrentLinkedQueue<Long>();
        var claims = new ConcurrentLinkedQueue<Long>();
        var results = new ConcurrentLinkedQueue<Long>();
        AtomicLong refused = new AtomicLong(), errors = new AtomicLong();
        long start = System.nanoTime(), end = start + 20_000_000_000L;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int u = 0; u < 40; u++) {
                String me = token("load" + run + u);
                pool.submit(() -> {
                    while (System.nanoTime() < end) {
                        long t = System.nanoTime();
                        int s = call("POST", "/api/v1/submissions", me, body).statusCode();
                        if (s == 202) accepted.add((System.nanoTime() - t) / 1000);
                        else if (s == 429) { refused.incrementAndGet(); Thread.sleep(50); }
                        else errors.incrementAndGet();
                    }
                    return 0;
                });
            }
            for (int r = 0; r < 16; r++) {
                String name = "pretended-" + r;
                pool.submit(() -> {
                    while (true) {
                        long t = System.nanoTime();
                        var c = call("POST", "/internal/v1/tasks/claim", RUNNER, "{\"runner\":\"" + name + "\",\"waitSeconds\":1}");
                        if (c.statusCode() == 204) { if (System.nanoTime() > end) return 0; continue; }
                        if (c.statusCode() != 200) { errors.incrementAndGet(); continue; }
                        claims.add((System.nanoTime() - t) / 1000);
                        String id = find("\"taskId\":(\\d+)", c.body()), attempt = find("\"attempt\":(\\d+)", c.body());
                        StringBuilder tests = new StringBuilder();
                        Matcher m = Pattern.compile("\"no\":(\\d+)").matcher(c.body());
                        while (m.find()) tests.append(tests.isEmpty() ? "" : ",").append("{\"no\":").append(m.group(1)).append(",\"verdict\":\"ACCEPTED\",\"cpuMillis\":1,\"wallMillis\":1,\"memoryKb\":1,\"runs\":1,\"detail\":\"\"}");
                        String answer = c.body().contains("\"COMPILE\"") ? "{\"attempt\":" + attempt + ",\"compiled\":true,\"message\":\"\",\"files\":{\"main.py\":\"cHJpbnQoMSk=\"}}" : "{\"attempt\":" + attempt + ",\"tests\":[" + tests + "]}";
                        t = System.nanoTime();
                        if (call("POST", "/internal/v1/tasks/" + id + "/result", RUNNER, answer).statusCode() == 204) results.add((System.nanoTime() - t) / 1000);
                        else errors.incrementAndGet();
                    }
                });
            }
        }
        double all = (System.nanoTime() - start) / 1e9;
        report("submissions accepted", new ArrayList<>(accepted), 20);
        report("tasks claimed (with waiting)", new ArrayList<>(claims), all);
        report("results taken", new ArrayList<>(results), all);
        System.out.printf("refused with 429: %d, errors: %d, queue empty %.1f s after the start%n", refused.get(), errors.get(), all);
    }

    static void verdicts() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 6);
        String[][] mix = {{"tide-marks", "JAVA", source("TideMarks.java"), "ACCEPTED"}, {"tide-marks", "PYTHON", source("tide_marks.py"), "ACCEPTED"}, {"calm-voyage", "PYTHON", source("calm_voyage.py"), "ACCEPTED"},
                {"seed-mixture", "PYTHON", source("seed_mixture.py"), "ACCEPTED"}, {"tide-marks", "PYTHON", source("tide_marks_wrong.py"), "WRONG_ANSWER"}};
        var accept = new ConcurrentLinkedQueue<Long>();
        List<ConcurrentLinkedQueue<Long>> done = Arrays.stream(mix).map(m -> new ConcurrentLinkedQueue<Long>()).toList();
        AtomicLong wrong = new AtomicLong(), tests = new AtomicLong();
        long start = System.nanoTime(), end = start + 60_000_000_000L;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int u = 0; u < 6; u++) {
                int first = u;
                String me = token("real" + run + u);
                pool.submit(() -> {
                    for (int i = first; System.nanoTime() < end; i++) {
                        String[] m = mix[i % mix.length];
                        long t = System.nanoTime();
                        var a = call("POST", "/api/v1/submissions", me, submission(m[0], m[1], m[2]));
                        accept.add((System.nanoTime() - t) / 1000);
                        String at = a.headers().firstValue("Location").orElseThrow(), answer, verdict;
                        do {
                            answer = call("GET", at + "?wait=20", me, "").body();
                            verdict = find("\"verdict\":\"([A-Z_]+)\",\"failedTest\"", answer);
                        } while (verdict == null);
                        done.get(i % mix.length).add((System.nanoTime() - t) / 1000);
                        tests.addAndGet(Pattern.compile("\"no\":").matcher(answer).results().count());
                        if (!verdict.equals(m[3])) { wrong.incrementAndGet(); System.out.println("unexpected " + verdict + " for " + m[0] + " " + m[1] + ": " + answer); }
                    }
                    return 0;
                });
            }
        }
        double all = (System.nanoTime() - start) / 1e9;
        report("submissions accepted", new ArrayList<>(accept), all);
        List<Long> every = new ArrayList<>();
        done.forEach(every::addAll);
        report("time to verdict, all", every, all);
        for (int i = 0; i < mix.length; i++) report("  " + mix[i][0] + " " + mix[i][1] + (i == 4 ? " wrong" : ""), new ArrayList<>(done.get(i)), all);
        System.out.printf("test cases run: %d (%.1f/s), unexpected verdicts: %d%n", tests.get(), tests.get() / all, wrong.get());
    }

    static void noise() throws Exception {
        String me = token("noise" + UUID.randomUUID().toString().substring(0, 6)), source = source("calm_voyage.py");
        List<Long> cpu = new ArrayList<>(), wall = new ArrayList<>();
        long repeated = 0;
        for (int i = 0; i < 8; i++) {
            String at = call("POST", "/api/v1/submissions", me, submission("calm-voyage", "PYTHON", source)).headers().firstValue("Location").orElseThrow(), answer;
            do answer = call("GET", at + "?wait=20", me, "").body(); while (!answer.contains("\"state\":\"FINISHED\""));
            Matcher m = Pattern.compile("\"no\":10,\"verdict\":\"([A-Z_]+)\",\"cpuMillis\":(\\d+),\"wallMillis\":(\\d+),\"memoryKb\":\\d+,\"runs\":(\\d+)").matcher(answer);
            if (!m.find()) { System.out.println("no result for test 10: " + answer); continue; }
            cpu.add(Long.parseLong(m.group(2)) * 1000);
            wall.add(Long.parseLong(m.group(3)) * 1000);
            repeated += Long.parseLong(m.group(4)) - 1;
        }
        report("processor time of test 10", cpu, 1);
        report("wall time of test 10", wall, 1);
        System.out.println("repeated runs: " + repeated);
    }
}
