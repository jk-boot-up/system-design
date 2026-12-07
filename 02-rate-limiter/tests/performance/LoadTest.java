import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Closed-loop load test for the decision API; no dependencies. Run (JDK 25):
 *   java tests/performance/LoadTest.java [baseUrl] [seconds] [concurrency] [keys] [p99BudgetMs]
 * Defaults: http://localhost:19180 10 4 10000 5. Exit code 1 if p99 exceeds the budget or any call is not 200/429.
 * It measures the service plus its Redis on THIS machine; treat the numbers as a regression guard, not a capacity claim.
 */
public class LoadTest {
    public static void main(String[] a) throws Exception {
        String base = a.length > 0 ? a[0] : "http://localhost:19180";
        int seconds = a.length > 1 ? Integer.parseInt(a[1]) : 10;
        int concurrency = a.length > 2 ? Integer.parseInt(a[2]) : 4;
        int keys = a.length > 3 ? Integer.parseInt(a[3]) : 10_000;
        double budgetMs = a.length > 4 ? Double.parseDouble(a[4]) : 5.0;

        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();
        URI uri = URI.create(base + "/api/v1/decisions");
        long[][] latencies = new long[concurrency][];
        AtomicLong allowed = new AtomicLong(), denied = new AtomicLong(), errors = new AtomicLong();

        warmUp(client, uri);
        long deadline = System.nanoTime() + seconds * 1_000_000_000L;
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int w = 0; w < concurrency; w++) {
                final int id = w;
                pool.submit(() -> {
                    long[] buf = new long[1 << 20];
                    int n = 0;
                    java.util.Random rnd = new java.util.Random(id);
                    while (System.nanoTime() < deadline && n < buf.length) {
                        String body = "{\"rule\":\"api\",\"key\":\"user-" + rnd.nextInt(keys) + "\"}";
                        HttpRequest req = HttpRequest.newBuilder(uri).header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString(body)).timeout(Duration.ofSeconds(2)).build();
                        long t0 = System.nanoTime();
                        try {
                            int s = client.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
                            buf[n++] = System.nanoTime() - t0;
                            if (s == 200) allowed.incrementAndGet(); else if (s == 429) denied.incrementAndGet(); else errors.incrementAndGet();
                        } catch (Exception e) {
                            errors.incrementAndGet();
                        }
                    }
                    latencies[id] = Arrays.copyOf(buf, n);
                });
            }
        }
        long[] all = Arrays.stream(latencies).filter(x -> x != null).flatMapToLong(Arrays::stream).sorted().toArray();
        double p50 = pct(all, 0.50), p99 = pct(all, 0.99), p999 = pct(all, 0.999);
        System.out.printf("requests=%d  rate=%.0f/s  allowed=%d denied=%d errors=%d%n", all.length, all.length / (double) seconds, allowed.get(), denied.get(), errors.get());
        System.out.printf("latency ms: p50=%.2f  p99=%.2f  p99.9=%.2f  max=%.2f  (budget p99 %.1f)%n", p50, p99, p999, all.length == 0 ? 0 : all[all.length - 1] / 1e6, budgetMs);
        if (errors.get() > 0 || all.length == 0 || p99 > budgetMs) {
            System.out.println("FAILED");
            System.exit(1);
        }
        System.out.println("OK");
    }

    private static void warmUp(HttpClient client, URI uri) throws Exception {
        for (int i = 0; i < 2000; i++) {
            client.send(HttpRequest.newBuilder(uri).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"rule\":\"api\",\"key\":\"warm-" + (i % 50) + "\"}")).build(), HttpResponse.BodyHandlers.discarding());
        }
    }

    private static double pct(long[] sorted, double p) {
        return sorted.length == 0 ? 0 : sorted[(int) Math.min(sorted.length - 1, Math.ceil(p * sorted.length) - 1)] / 1e6;
    }
}
