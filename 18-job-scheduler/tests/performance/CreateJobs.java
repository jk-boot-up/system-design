import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

/** Creates many jobs over HTTP with a fixed number of requests in flight: java CreateJobs.java prefix count runAt-or-cron parallel */
public class CreateJobs {
    public static void main(String[] a) throws Exception {
        String prefix = a[0], when = a[2].contains("*") ? "\"cron\":\"" + a[2] + "\"" : "\"runAt\":\"" + Instant.parse(a[2]) + "\"";
        int count = Integer.parseInt(a[1]), parallel = Integer.parseInt(a[3]);
        String body = "{" + when + ",\"tasks\":[{\"handler\":\"noop\"}]}";
        String[] nodes = {"http://127.0.0.1:20881", "http://127.0.0.1:20882"};
        long[] took = new long[count];
        AtomicInteger bad = new AtomicInteger();
        Semaphore room = new Semaphore(parallel);
        long start = System.nanoTime();
        try (HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build(); var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < count; i++) {
                room.acquire();
                int n = i;
                threads.submit(() -> {
                    long t = System.nanoTime();
                    try {
                        int s = http.send(HttpRequest.newBuilder(URI.create(nodes[n % 2] + "/v1/jobs/" + prefix + "-" + n)).header("Authorization", "Bearer local-client-token-demo")
                                .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
                        if (s != 200) bad.incrementAndGet();
                    } catch (Exception e) { bad.incrementAndGet(); } finally { took[n] = System.nanoTime() - t; room.release(); }
                });
            }
        }
        double s = (System.nanoTime() - start) / 1e9;
        Arrays.sort(took);
        System.out.printf("created %d jobs in %.1f s: %.0f per second, p50 %.1f ms, p95 %.1f ms, p99 %.1f ms, %d errors%n", count, s, count / s,
                took[count / 2] / 1e6, took[(int) (count * .95)] / 1e6, took[(int) (count * .99)] / 1e6, bad.get());
        if (bad.get() > 0) System.exit(1);
    }
}
