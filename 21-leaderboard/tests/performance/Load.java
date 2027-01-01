import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.SplittableRandom;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

/**
 * Load from this computer, no tool needed: java Load.java http://localhost:21181 http://localhost:21182
 *
 * The steady part sends at fixed times, whether earlier answers are back or not, and counts the latency from the moment a request was DUE. A generator that waits
 * for each answer would stop asking exactly while the server is slow and so hide its worst moments. The other parts send as fast as 32 clients can, to find the limit.
 */
public class Load {
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).executor(Executors.newVirtualThreadPerTaskExecutor()).build();
    static String[] nodes;
    static final AtomicInteger turn = new AtomicInteger();

    interface Call { int send(SplittableRandom random) throws Exception; }

    public static void main(String[] args) throws Exception {
        nodes = args;
        String[] tokens = new String[400];
        for (int i = 0; i < tokens.length; i++) tokens[i] = json(post("/api/v1/dev/token", null, "{\"player\":\"load-" + i + "\"}").body(), "token");

        Call top = r -> get("/api/v1/boards/season/top?limit=10");
        Call exact = r -> get("/api/v1/boards/season/players/player-" + (1 + r.nextInt(1_000_000)) + "?rank=exact");
        Call auto = r -> get("/api/v1/boards/season/players/player-" + (1 + r.nextInt(1_000_000)));
        Call around = r -> get("/api/v1/boards/season/players/player-" + (1 + r.nextInt(1_000_000)) + "/neighbours?radius=5");
        ConcurrentLinkedQueue<String> free = new ConcurrentLinkedQueue<>(Arrays.asList(tokens));     // one game at a time per player
        Call game = r -> {
            String t = free.poll();
            if (t == null) return 599;
            try {
                HttpResponse<String> run = post("/api/v1/runs", t, "");
                if (run.statusCode() != 201) return run.statusCode();
                return post("/api/v1/scores", t, "{\"runToken\":\"" + json(run.body(), "token") + "\",\"score\":" + r.nextInt(1001) + "}").statusCode();
            } finally {
                free.add(t);
            }
        };
        System.out.println("-- warm-up, 8 s, not counted");
        full(8, 16, r -> { top.send(r); exact.send(r); auto.send(r); around.send(r); return game.send(r); });
        System.out.println("-- as fast as 32 clients can");
        print("head of the board", full(6, 32, top));
        print("rank, counted in all shards", full(6, 32, exact));
        print("rank, auto (mostly estimated)", full(6, 32, auto));
        print("five neighbours each way", full(6, 32, around));
        print("whole game (run and score)", full(8, 32, game));
        Call mix = r -> {
            int dice = r.nextInt(100);
            return (dice < 50 ? top : dice < 75 ? auto : dice < 90 ? around : game).send(r);
        };
        System.out.println("-- mixed: 50 % head, 25 % rank, 15 % neighbours, 10 % whole games");
        Result limit = full(8, 32, mix);
        print("mixed, as fast as possible", limit);
        int half = (int) (limit.nanos().size() / limit.seconds() / 2);
        print("mixed, steady at half of that", steady(15, half, mix));
        System.out.println("-- three times as much as it can take, for 5 s");
        print("mixed, overloaded", steady(5, half * 6, mix));
        Thread.sleep(3000);
        print("mixed, steady again", steady(5, half, mix));
    }

    record Result(double seconds, List<Long> nanos, int refused, int failed) {}

    static Result full(int seconds, int clients, Call call) throws Exception {
        ConcurrentLinkedQueue<Long> nanos = new ConcurrentLinkedQueue<>();
        AtomicInteger refused = new AtomicInteger(), failed = new AtomicInteger();
        long began = System.nanoTime(), end = began + seconds * 1_000_000_000L;
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int c = 0; c < clients; c++) {
                SplittableRandom random = new SplittableRandom(1000 + c);
                pool.submit(() -> {
                    while (System.nanoTime() < end) {
                        long t = System.nanoTime();
                        if (one(call, random, refused, failed)) nanos.add(System.nanoTime() - t);
                    }
                });
            }
        }
        return new Result((System.nanoTime() - began) / 1e9, new ArrayList<>(nanos), refused.get(), failed.get());
    }

    static Result steady(int seconds, int perSecond, Call call) throws Exception {
        ConcurrentLinkedQueue<Long> nanos = new ConcurrentLinkedQueue<>();
        AtomicInteger refused = new AtomicInteger(), failed = new AtomicInteger();
        SplittableRandom seeds = new SplittableRandom(77);
        long began = System.nanoTime(), gap = 1_000_000_000L / perSecond;
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < seconds * perSecond; i++) {
                long due = began + i * gap;
                while (System.nanoTime() < due) LockSupport.parkNanos(due - System.nanoTime());
                SplittableRandom random = seeds.split();
                pool.submit(() -> {
                    if (one(call, random, refused, failed)) nanos.add(System.nanoTime() - due);
                });
            }
        }
        return new Result((System.nanoTime() - began) / 1e9, new ArrayList<>(nanos), refused.get(), failed.get());
    }

    /** @return whether the request was served; only those count for throughput and latency */
    static boolean one(Call call, SplittableRandom random, AtomicInteger refused, AtomicInteger failed) {
        try {
            int status = call.send(random);
            if (status < 400) return true;
            (status == 503 ? refused : failed).incrementAndGet();
        } catch (Exception e) {
            failed.incrementAndGet();
        }
        return false;
    }

    static void print(String what, Result r) {
        long[] t = r.nanos().stream().mapToLong(Long::longValue).sorted().toArray();
        System.out.printf(Locale.ROOT, "%-32s %,7.0f /s   p50 %6.1f ms   p95 %6.1f ms   p99 %6.1f ms   max %6.1f ms   %,d served, %,d refused, %,d failed%n", what, t.length / r.seconds(),
                at(t, .50), at(t, .95), at(t, .99), at(t, 1), t.length, r.refused(), r.failed());
    }

    static double at(long[] sorted, double p) { return sorted[Math.min(sorted.length - 1, (int) (p * sorted.length))] / 1e6; }

    static String node() { return nodes[Math.floorMod(turn.getAndIncrement(), nodes.length)]; }

    static int get(String path) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(node() + path)).timeout(java.time.Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    static HttpResponse<String> post(String path, String token, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(node() + path)).timeout(java.time.Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static String json(String body, String field) {
        int at = body.indexOf("\"" + field + "\":\"") + field.length() + 4;
        return body.substring(at, body.indexOf('"', at));
    }
}
