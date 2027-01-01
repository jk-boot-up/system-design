import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Load on the compose stack: java tests/performance/LoadTest.java
 * Closed loop: every worker sends its next request when the last one is answered. Seven phases of about ten seconds, the last with one node stopped.
 */
public class LoadTest {
    static final String[] GATEWAYS = {"localhost:21401", "localhost:21402"};
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    static final String BUCKET = "load-" + System.currentTimeMillis();
    static final int SECONDS = Integer.getInteger("seconds", 10);
    static final byte[] SMALL = new byte[16 << 10], LARGE = new byte[8 << 20];

    interface Request { int send(int worker, int turn) throws Exception; }

    public static void main(String[] a) throws Exception {
        new Random(1).nextBytes(SMALL);
        new Random(2).nextBytes(LARGE);
        check(call("PUT", "/" + BUCKET, null, 0), 200);
        System.out.printf("%-34s %8s %8s %9s %8s %8s %8s %7s%n", "phase", "workers", "req/s", "MB/s", "p50 ms", "p95 ms", "p99 ms", "errors");
        phase("warm-up, not counted", 8, 5, (w, t) -> put("warm/" + w + "/" + t % 50, SMALL, w));
        long[] small = phase("write 16 KiB (3 copies)", 16, SECONDS, (w, t) -> put("s/" + w + "/" + t % 200, SMALL, w));
        for (int w = 0; w < 16; w++) for (int t = 0; t < 20; t++) check(put("r/" + w + "/" + t, SMALL, w), 200);
        phase("read 16 KiB", 16, SECONDS, (w, t) -> get("r/" + (w + t) % 16 + "/" + t % 20, SMALL.length, w));
        phase("list 100 names", 8, SECONDS, (w, t) -> get("?prefix=r%2F&limit=100", -1, w));
        phase("write 8 MiB (4+2)", 4, SECONDS, (w, t) -> put("l/" + w + "/" + t % 4, LARGE, w));
        for (int w = 0; w < 4; w++) check(put("big/" + w, LARGE, w), 200);
        phase("read 8 MiB", 4, SECONDS, (w, t) -> get("big/" + (w + t) % 4, LARGE.length, w));
        compose("stop", "-t", "1", "node-4");
        Thread.sleep(6000);
        phase("read 8 MiB, one node stopped", 4, SECONDS, (w, t) -> get("big/" + (w + t) % 4, LARGE.length, w));
        compose("start", "node-4");
    }

    static void compose(String... args) throws Exception {
        var command = new java.util.ArrayList<>(List.of("docker", "compose", "-f", "deploy/compose/compose.yaml"));
        command.addAll(List.of(args));
        new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor();
    }

    static long[] phase(String name, int workers, int seconds, Request r) throws Exception {
        var times = new ConcurrentLinkedQueue<Long>();
        AtomicLong errors = new AtomicLong(), bytes = new AtomicLong();
        long end = System.nanoTime() + seconds * 1_000_000_000L, began = System.nanoTime();
        var done = new CountDownLatch(workers);
        for (int w = 0; w < workers; w++) {
            int worker = w;
            Thread.ofVirtual().start(() -> {
                for (int turn = 0; System.nanoTime() < end; turn++) {
                    long t = System.nanoTime();
                    try {
                        int status = r.send(worker, turn);
                        if (status >= 300) errors.incrementAndGet(); else times.add(System.nanoTime() - t);
                    } catch (Exception e) { errors.incrementAndGet(); }
                }
                done.countDown();
            });
        }
        done.await();
        double took = (System.nanoTime() - began) / 1e9;
        long[] sorted = times.stream().mapToLong(Long::longValue).sorted().toArray();
        int size = name.contains("16 KiB") ? SMALL.length : name.contains("8 MiB") ? LARGE.length : 0;
        System.out.printf("%-34s %8d %8.0f %9.1f %8.1f %8.1f %8.1f %7d%n", name, workers, sorted.length / took, sorted.length / took * size / 1e6, at(sorted, .5), at(sorted, .95), at(sorted, .99), errors.get());
        return sorted;
    }

    static double at(long[] sorted, double q) { return sorted.length == 0 ? 0 : sorted[(int) Math.min(sorted.length - 1, sorted.length * q)] / 1e6; }
    static void check(int status, int expected) { if (status != expected) throw new IllegalStateException("status " + status); }
    static int put(String key, byte[] body, int worker) throws Exception { return call("PUT", "/" + BUCKET + "/" + key, body, worker); }

    static int get(String key, int length, int worker) throws Exception {
        var r = request("GET", "/" + BUCKET + (key.startsWith("?") ? key : "/" + key), null, worker);
        HttpResponse<InputStream> a = HTTP.send(r, HttpResponse.BodyHandlers.ofInputStream());
        long n = 0;
        try (InputStream in = a.body()) { byte[] b = new byte[64 << 10]; for (int x; (x = in.read(b)) > 0; ) n += x; }
        if (a.statusCode() == 200 && length >= 0 && n != length) throw new IllegalStateException("short answer");
        return a.statusCode();
    }

    static int call(String method, String path, byte[] body, int worker) throws Exception { return HTTP.send(request(method, path, body, worker), HttpResponse.BodyHandlers.discarding()).statusCode(); }

    static HttpRequest request(String method, String pathAndQuery, byte[] body, int worker) throws Exception {
        String host = GATEWAYS[worker % 2], user = "demo", secret = "demo-secret-only-for-local-use", hash = "UNSIGNED-PAYLOAD";
        String stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC).format(Instant.now()), day = stamp.substring(0, 8);
        String[] p = pathAndQuery.split("\\?", 2);
        String query = p.length == 1 ? "" : String.join("&", Arrays.stream(p[1].split("&")).sorted().toList());
        String canonical = method + "\n" + p[0] + "\n" + query + "\nhost:" + host + "\nx-amz-content-sha256:" + hash + "\nx-amz-date:" + stamp + "\n\nhost;x-amz-content-sha256;x-amz-date\n" + hash;
        String scope = day + "/us-east-1/s3/aws4_request";
        String toSign = "AWS4-HMAC-SHA256\n" + stamp + "\n" + scope + "\n" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        byte[] key = ("AWS4" + secret).getBytes(StandardCharsets.UTF_8);
        for (String s : new String[] {day, "us-east-1", "s3", "aws4_request", toSign}) {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            key = mac.doFinal(s.getBytes(StandardCharsets.UTF_8));
        }
        return HttpRequest.newBuilder(URI.create("http://" + host + pathAndQuery)).timeout(Duration.ofSeconds(30)).header("x-amz-date", stamp).header("x-amz-content-sha256", hash)
                .header("Authorization", "AWS4-HMAC-SHA256 Credential=" + user + "/" + scope + ", SignedHeaders=host;x-amz-content-sha256;x-amz-date, Signature=" + HexFormat.of().formatHex(key))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body)).build();
    }
}
