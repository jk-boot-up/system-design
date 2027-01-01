package com.jkbootup.scheduler.worker;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** {@code worker} runs tasks; {@code target} is the small system that the demo jobs write to. */
public final class Main {
    private Main() {}

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(env("PORT", "8080"));
        if (args.length > 0 && args[0].equals("target")) {
            new TargetServer(port);
            Worker.log("target listens on " + port);
            return;
        }
        String id = env("WORKER_ID", "worker-" + ProcessHandle.current().pid());
        String token = env("SCHEDULER_WORKER_TOKEN", null);
        if (token == null) throw new IllegalStateException("set SCHEDULER_WORKER_TOKEN");
        Map<String, Handler> handlers = Handlers.all(id, env("TARGET_URL", "http://localhost:20895"));
        Scheduler scheduler = new HttpScheduler(List.of(env("SCHEDULER_URLS", "http://localhost:20881").split(",")), token, id, handlers.keySet());
        Worker w = new Worker(scheduler, handlers, Integer.parseInt(env("SLOTS", "16")), System::nanoTime).start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            w.drain(Duration.ofSeconds(Integer.parseInt(env("DRAIN_SECONDS", "8"))));
            Worker.log(id + " stopped");
        }));
        HttpServer health = HttpServer.create(new InetSocketAddress(port), 0);
        health.createContext("/healthz", x -> TargetServer.answer(x, 200, Map.of("status", "UP", "running", w.running())));
        health.createContext("/metrics", x -> TargetServer.answer(x, 200, """
                # TYPE worker_attempts_total counter
                worker_attempts_total{end="succeeded"} %d
                worker_attempts_total{end="failed"} %d
                worker_attempts_total{end="released"} %d
                worker_attempts_total{end="abandoned"} %d
                worker_attempts_total{end="refused"} %d
                # TYPE worker_running gauge
                worker_running %d
                """.formatted(w.succeeded.sum(), w.failed.sum(), w.released.sum(), w.abandoned.sum(), w.refused.sum(), w.running())));
        health.start();
        Worker.log(id + " started with handlers " + handlers.keySet());
    }

    private static String env(String name, String otherwise) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? otherwise : v;
    }
}
