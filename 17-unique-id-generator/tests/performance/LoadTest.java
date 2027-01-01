import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Closed-loop load on both nodes: ./run.sh load [seconds per phase, default 12] [callers, default 32]
 *
 * <p>A closed loop measures what the nodes can do, not what users feel at a given arrival rate: a slow answer also slows the next question down.
 */
public class LoadTest {
    static final String[] NODES = System.getProperty("nodes", "http://127.0.0.1:20781,http://127.0.0.1:20782").split(",");
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();

    public static void main(String[] a) throws Exception {
        int seconds = a.length > 0 ? Integer.parseInt(a[0]) : 12, callers = a.length > 1 ? Integer.parseInt(a[1]) : 32;
        send(HttpRequest.newBuilder(URI.create(NODES[0] + "/v1/series/load")).header("X-Operator-Key", "local-operator-key")
                .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString("{\"startAt\":1}")).build());
        phase("warm-up", "/v1/ids/snowflake?count=10", 10, 20, callers, false);
        phase("warm-up", "/v1/ids/uuid7?count=100", 100, 5, callers, false);
        phase("warm-up", "/v1/series/load/numbers?count=100", 100, 5, callers, false);
        System.out.printf("%n%-34s %10s %12s %8s %8s %8s %8s%n", "phase", "calls/s", "ids/s", "p50 ms", "p95 ms", "p99 ms", "failed");
        phase("snowflake, one a call", "/v1/ids/snowflake", 1, seconds, callers, true);
        phase("snowflake, 100 a call", "/v1/ids/snowflake?count=100", 100, seconds, callers, true);
        phase("snowflake, 1000 a call", "/v1/ids/snowflake?count=1000", 1000, seconds, callers, true);
        phase("UUID version 7, 100 a call", "/v1/ids/uuid7?count=100", 100, seconds, callers, true);
        phase("number series, 100 a call", "/v1/series/load/numbers?count=100", 100, seconds, callers, true);
    }

    static int send(HttpRequest r) throws Exception {
        return HTTP.send(r, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    static void phase(String name, String path, int perCall, int seconds, int callers, boolean print) throws Exception {
        List<long[]> times = new ArrayList<>();
        AtomicLong failed = new AtomicLong();
        var reasons = new java.util.concurrent.ConcurrentHashMap<String, Integer>();
        List<Thread> threads = new ArrayList<>();
        long start = System.nanoTime(), end = start + seconds * 1_000_000_000L;
        for (int c = 0; c < callers; c++) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(NODES[c % NODES.length] + path)).timeout(Duration.ofSeconds(10))
                    .POST(HttpRequest.BodyPublishers.noBody()).build();
            threads.add(Thread.ofPlatform().start(() -> {
                long[] mine = new long[1 << 17];
                int n = 0;
                for (long t = System.nanoTime(); t < end && n < mine.length; ) {
                    boolean ok;
                    try {
                        int status = send(request);
                        ok = status == 200;
                        if (!ok) reasons.merge("status " + status, 1, Integer::sum);
                    } catch (Exception e) {
                        ok = false;
                        reasons.merge(e.toString(), 1, Integer::sum);
                    }
                    long now = System.nanoTime();
                    if (ok) mine[n++] = now - t; else failed.incrementAndGet();
                    t = now;
                }
                synchronized (times) {
                    times.add(Arrays.copyOf(mine, n));
                }
            }));
        }
        for (Thread t : threads) t.join();
        double took = (System.nanoTime() - start) / 1e9;
        long[] all = times.stream().flatMapToLong(Arrays::stream).sorted().toArray();
        if (print) System.out.printf("%-34s %,10.0f %,12.0f %8.2f %8.2f %8.2f %8d%n", name, all.length / took, all.length * (double) perCall / took,
                at(all, .50), at(all, .95), at(all, .99), failed.get());
        if (print && !reasons.isEmpty()) System.out.println("    " + reasons);
    }

    static double at(long[] sorted, double q) {
        return sorted.length == 0 ? 0 : sorted[(int) (q * (sorted.length - 1))] / 1e6;
    }
}
