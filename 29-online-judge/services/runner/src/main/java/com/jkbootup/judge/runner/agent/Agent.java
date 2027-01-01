package com.jkbootup.judge.runner.agent;

import com.jkbootup.judge.runner.agent.Messages.Result;
import com.jkbootup.judge.runner.agent.Messages.Task;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The half of a runner that may use the network: claims a task, keeps its lease alive, hands the program to the sandbox, reports back. It never
 * starts anything itself. On SIGTERM it finishes the task in hand and takes no new one.
 */
public final class Agent {
    private static final int CLAIM_WAIT_SECONDS = 10, BEAT_MILLIS = 4_000;

    private final String name;
    private final JudgeApi api;
    private final TaskRunner tasks;
    private final TaskRunner.Sandboxes sandboxes;
    private final BlobCache blobs;
    private final AtomicBoolean stopping = new AtomicBoolean();
    private final AtomicLong finished = new AtomicLong(), refused = new AtomicLong(), released = new AtomicLong(), cancelled = new AtomicLong(), busyMillis = new AtomicLong();
    private volatile boolean sandboxUp;

    Agent(String name, JudgeApi api, TaskRunner.Sandboxes sandboxes, long cacheBytes) {
        this.name = name;
        this.api = api;
        this.sandboxes = sandboxes;
        this.blobs = new BlobCache(cacheBytes, api::blob);
        this.tasks = new TaskRunner(name, sandboxes, blobs);
    }

    public static void main(String[] args) throws Exception {
        String name = env("JUDGE_RUNNER_NAME", java.net.InetAddress.getLocalHost().getHostName());
        Path socket = Path.of(env("JUDGE_SOCKET", "/link/sandbox.sock"));
        Agent agent = new Agent(name, new JudgeApi(env("JUDGE_URL", "http://localhost:21980"), require("JUDGE_RUNNER_TOKEN")),
                () -> SandboxClient.connect(socket), Long.parseLong(env("JUDGE_CACHE_BYTES", "20000000")));
        HttpServer health = agent.serveHealth(Integer.parseInt(env("JUDGE_HEALTH_PORT", "8081")));
        Thread loop = Thread.currentThread();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            agent.stopping.set(true);
            try {
                loop.join(25_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            health.stop(0);
        }));
        agent.loop();
    }

    void loop() throws InterruptedException {
        log("started");
        while (!stopping.get()) {
            // No sandbox, no claim: a runner that cannot run must not take work away from one that can.
            if (!(sandboxUp = sandboxAnswers())) {
                Thread.sleep(500);
                continue;
            }
            try {
                Optional<Task> task = api.claim(name, CLAIM_WAIT_SECONDS);
                if (task.isPresent()) work(task.get());
            } catch (IOException e) {
                log("judge-service cannot be reached: " + e);
                Thread.sleep(1000);
            }
        }
        log("stopped after the task in hand");
    }

    void work(Task task) throws InterruptedException {
        AtomicBoolean lost = new AtomicBoolean();
        long started = System.nanoTime();
        Thread beat = Thread.ofVirtual().start(() -> keepLease(task, lost));
        try {
            Optional<Result> result = tasks.work(task, lost::get);
            if (result.isEmpty()) {
                cancelled.incrementAndGet();
            } else if (deliver(task, result.get())) {
                finished.incrementAndGet();
            } else {
                refused.incrementAndGet();
                log("result of task " + task.taskId() + " attempt " + task.attempt() + " refused: the task was cancelled, or somebody else has it now");
            }
        } catch (IOException e) {
            released.incrementAndGet();
            log("task " + task.taskId() + " given back: " + e);
            try {
                api.release(task, name, String.valueOf(e.getMessage()));
            } catch (IOException unreachable) {
                // The lease runs out by itself.
            }
        } finally {
            beat.interrupt();
            busyMillis.addAndGet((System.nanoTime() - started) / 1_000_000);
        }
    }

    /** The work is done and only the message can fail, so it is sent again for a while. The attempt number keeps that safe. */
    private boolean deliver(Task task, Result result) throws IOException, InterruptedException {
        for (int i = 0; ; i++) {
            try {
                return api.finish(task, result);
            } catch (IOException e) {
                if (i == 4) throw e;
                Thread.sleep(200L << i);
            }
        }
    }

    private void keepLease(Task task, AtomicBoolean lost) {
        try {
            while (true) {
                Thread.sleep(BEAT_MILLIS);
                try {
                    if (!api.beat(task, name)) {
                        lost.set(true);
                        return;
                    }
                } catch (IOException e) {
                    log("heartbeat failed: " + e);              // the next one may arrive in time
                }
            }
        } catch (InterruptedException finished) {
            // The task is over.
        }
    }

    private boolean sandboxAnswers() {
        try (SandboxClient ignored = sandboxes.open()) {
            return true;
        } catch (IOException e) {
            if (sandboxUp) log("the sandbox does not answer: " + e);
            return false;
        }
    }

    private HttpServer serveHealth(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/health", x -> {
            byte[] body = (sandboxUp ? "UP" : "SANDBOX DOWN").getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(sandboxUp ? 200 : 503, body.length);
            try (var o = x.getResponseBody()) { o.write(body); }
        });
        server.createContext("/metrics", x -> {
            byte[] body = metrics().getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().set("Content-Type", "text/plain; version=0.0.4");
            x.sendResponseHeaders(200, body.length);
            try (var o = x.getResponseBody()) { o.write(body); }
        });
        server.start();
        return server;
    }

    private String metrics() {
        return """
                # TYPE judge_runner_tasks_total counter
                judge_runner_tasks_total{result="finished"} %d
                judge_runner_tasks_total{result="refused"} %d
                judge_runner_tasks_total{result="released"} %d
                judge_runner_tasks_total{result="cancelled"} %d
                # TYPE judge_runner_busy_seconds_total counter
                judge_runner_busy_seconds_total %s
                # TYPE judge_runner_sandbox_up gauge
                judge_runner_sandbox_up %d
                # TYPE judge_runner_blob_cache_bytes gauge
                judge_runner_blob_cache_bytes %d
                """.formatted(finished.get(), refused.get(), released.get(), cancelled.get(), busyMillis.get() / 1000.0, sandboxUp ? 1 : 0, blobs.bytes());
    }

    private static String env(String name, String otherwise) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? otherwise : v;
    }

    private static String require(String name) {
        String v = System.getenv(name);
        if (v == null || v.length() < 32) throw new IllegalStateException(name + " must be set, with at least 32 characters");
        return v;
    }

    private static void log(String message) { System.out.println(java.time.Instant.now() + " agent " + message); }
}
