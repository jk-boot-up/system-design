import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Closed-loop load test for GET /{key} on redirect-service; no dependencies. Run (JDK 25):
 *   java tests/performance/RedirectLoadTest.java [urlService] [redirectService] [seconds] [concurrency] [links] [p99BudgetMs]
 * Creates the links through url-service first. Exit code 1 if p99 exceeds the budget or any answer is not a 302.
 * Measures the service plus Redis/Postgres on THIS machine through Docker Desktop: a regression guard, not a capacity claim.
 */
public class RedirectLoadTest {
    public static void main(String[] a) throws Exception {
        String urlSvc = a.length > 0 ? a[0] : "http://localhost:19080";
        String red = a.length > 1 ? a[1] : "http://localhost:19081";
        int seconds = a.length > 2 ? Integer.parseInt(a[2]) : 10;
        int concurrency = a.length > 3 ? Integer.parseInt(a[3]) : 4;
        int links = a.length > 4 ? Integer.parseInt(a[4]) : 500;
        double budgetMs = a.length > 5 ? Double.parseDouble(a[5]) : 50.0;

        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(2)).build();
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < links; i++) {
            String body = "{\"target\":\"https://example.com/load/" + i + "\"}";
            String r = client.send(HttpRequest.newBuilder(URI.create(urlSvc + "/api/v1/links")).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).body();
            int s = r.indexOf("\"key\":\"") + 7;
            keys.add(r.substring(s, r.indexOf('"', s)));
        }
        for (String k : keys) client.send(HttpRequest.newBuilder(URI.create(red + "/" + k)).build(), HttpResponse.BodyHandlers.discarding());   // warm the cache

        long deadline = System.nanoTime() + seconds * 1_000_000_000L;
        long[][] lat = new long[concurrency][];
        AtomicLong ok = new AtomicLong(), bad = new AtomicLong();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int w = 0; w < concurrency; w++) {
                final int id = w;
                pool.submit(() -> {
                    long[] buf = new long[1 << 20];
                    int n = 0;
                    java.util.Random rnd = new java.util.Random(id);
                    while (System.nanoTime() < deadline && n < buf.length) {
                        HttpRequest req = HttpRequest.newBuilder(URI.create(red + "/" + keys.get(rnd.nextInt(keys.size())))).timeout(Duration.ofSeconds(2)).build();
                        long t0 = System.nanoTime();
                        try {
                            int s = client.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
                            buf[n++] = System.nanoTime() - t0;
                            if (s == 302) ok.incrementAndGet(); else bad.incrementAndGet();
                        } catch (Exception e) {
                            bad.incrementAndGet();
                        }
                    }
                    lat[id] = Arrays.copyOf(buf, n);
                });
            }
        }
        long[] all = Arrays.stream(lat).filter(x -> x != null).flatMapToLong(Arrays::stream).sorted().toArray();
        double p50 = pct(all, 0.50), p99 = pct(all, 0.99), p999 = pct(all, 0.999);
        System.out.printf("redirects=%d  rate=%.0f/s  ok=%d bad=%d%n", all.length, all.length / (double) seconds, ok.get(), bad.get());
        System.out.printf("latency ms: p50=%.2f  p99=%.2f  p99.9=%.2f  (budget p99 %.1f)%n", p50, p99, p999, budgetMs);
        if (bad.get() > 0 || all.length == 0 || p99 > budgetMs) { System.out.println("FAILED"); System.exit(1); }
        System.out.println("OK");
    }

    private static double pct(long[] sorted, double p) {
        return sorted.length == 0 ? 0 : sorted[(int) Math.min(sorted.length - 1, Math.ceil(p * sorted.length) - 1)] / 1e6;
    }
}
