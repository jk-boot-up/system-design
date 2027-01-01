import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Random;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * One minute of clicks against the compose stack: {@code ./run.sh load [clicks per second] [seconds]}.
 *
 * <p>Groups of 100 clicks are sent at fixed times, whether or not earlier ones were answered (an open model): a slow server then shows up as latency
 * and not as a smaller load. Three of ten clicks go to one ad; one of a hundred is sent twice. Meanwhile, once a second, a click on a new ad measures how
 * long it takes until the report shows it. At the end the reported numbers must equal the sent ones.
 */
public class LoadTest {
    static final String COLLECTOR = System.getProperty("collector", "http://127.0.0.1:21080"), REPORT = System.getProperty("report", "http://127.0.0.1:21081");
    static final String SECRET = "local-token-secret-local-token-secret", PARTNER = "local-partner-key-1", OPERATOR = "local-operator-key-1";
    static final int GROUP = 100, ADS = 250;
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    public static void main(String[] args) throws Exception {
        int perSecond = args.length > 0 ? Integer.parseInt(args[0]) : 5_000, seconds = args.length > 1 ? Integer.parseInt(args[1]) : 60;
        String run = "load" + System.currentTimeMillis() / 1000;
        long from = System.currentTimeMillis() / 60_000 * 60_000 - 60_000;
        AtomicLong sent = new AtomicLong(), copies = new AtomicLong(), repeated = new AtomicLong(), failed = new AtomicLong();
        Queue<String> reasons = new ConcurrentLinkedQueue<>();
        Queue<Double> latencies = new ConcurrentLinkedQueue<>(), visible = new ConcurrentLinkedQueue<>();
        System.out.printf("%,d clicks/s for %d s in groups of %d%n", perSecond, seconds, GROUP);

        long start = System.nanoTime(), gap = 1_000_000_000L * GROUP / perSecond;
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            threads.submit(() -> probe(run, seconds, visible));
            // A fixed seed would repeat the ids of an earlier run, and the system would rightly drop them as copies.
            Random random = new Random();
            for (long i = 0; i < (long) perSecond * seconds / GROUP; i++) {
                long due = start + i * gap, wait = due - System.nanoTime();
                if (wait > 0) Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
                long seed = random.nextLong();
                threads.submit(() -> {
                    String body = group(run, new Random(seed), copies);
                    // As the API asks of every sender: what was not confirmed is sent again, the same group with the same ids.
                    for (int attempt = 1; attempt <= 10; attempt++) {
                        String problem;
                        try {
                            int status = post(body).statusCode();
                            if (status == 202) {
                                latencies.add((System.nanoTime() - due) / 1e6);
                                sent.addAndGet(GROUP);
                                return null;
                            }
                            problem = "status " + status;
                        } catch (java.io.IOException e) {
                            problem = e.toString();
                        }
                        reasons.add(problem);
                        repeated.incrementAndGet();
                        Thread.sleep(1_000);
                    }
                    failed.incrementAndGet();
                    return null;
                });
            }
        }
        double took = (System.nanoTime() - start) / 1e9;
        System.out.printf("accepted %,d clicks in %.1f s = %,.0f clicks/s; %d groups sent again, %d given up%n", sent.get(), took, sent.get() / took, repeated.get(), failed.get());
        reasons.stream().collect(java.util.stream.Collectors.groupingBy(r -> r, java.util.stream.Collectors.counting())).forEach((r, n) -> System.out.println("  " + n + " x " + r));
        System.out.println("group of 100, from its due time to the answer:   " + percentiles(latencies, "ms"));
        System.out.println("one click, from its sending to the report:       " + percentiles(visible, "ms"));

        long expected = sent.get() - copies.get(), counted = 0, begin = System.nanoTime();
        while (System.nanoTime() - begin < 120_000_000_000L) {
            counted = billed(run, from);
            if (counted >= expected) break;
            Thread.sleep(200);
        }
        System.out.printf("all counted %.1f s after the last click%n", (System.nanoTime() - begin) / 1e9);
        Thread.sleep(2_000);
        counted = billed(run, from);
        System.out.printf("sent %,d, of them %,d copies; billed %,d, expected %,d: %s%n", sent.get(), copies.get(), counted, expected, counted == expected ? "EXACT" : "WRONG");
        if (counted != expected || failed.get() > 0) System.exit(1);
    }

    static String group(String run, Random random, AtomicLong copies) throws Exception {
        long now = System.currentTimeMillis();
        StringBuilder b = new StringBuilder("{\"clicks\":[");
        String previous = null;
        for (int i = 0; i < GROUP; i++) {
            String click;
            if (previous != null && random.nextInt(100) == 0) {
                click = previous;
                copies.incrementAndGet();
            } else {
                String ad = run + (random.nextInt(10) < 3 ? ".star" : ".ad-" + (int) Math.pow(ADS, random.nextDouble()));
                String id = new UUID(random.nextLong(), random.nextLong()).toString();
                click = "{\"token\":\"" + token(ad, id, now - 2_000 - random.nextInt(20_000)) + "\",\"clickedAt\":" + (now - random.nextInt(1_000)) + ",\"deviceId\":\"d" + id
                        + "\",\"ip\":\"" + id.substring(0, 13) + "\",\"userAgent\":\"ShopApp/2.0\"}";
            }
            b.append(i == 0 ? "" : ",").append(click);
            previous = click;
        }
        return b.append("]}").toString();
    }

    static String token(String ad, String id, long issuedAt) throws Exception {
        byte[] body = (ad + "|" + id + "|" + issuedAt + "|250000").getBytes(StandardCharsets.US_ASCII);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        var encoder = Base64.getUrlEncoder().withoutPadding();
        return encoder.encodeToString(body) + "." + encoder.encodeToString(Arrays.copyOf(mac.doFinal(body), 16));
    }

    static void probe(String run, int seconds, Queue<Double> visible) {
        for (int i = 0; i < seconds - 5; i++) {
            try {
                String ad = "probe-" + run + ".ad-" + i, id = UUID.randomUUID().toString();
                long now = System.currentTimeMillis(), start = System.nanoTime();
                post("{\"clicks\":[{\"token\":\"" + token(ad, id, now - 3_000) + "\",\"clickedAt\":" + now + ",\"deviceId\":\"p\",\"ip\":\"p" + i + "\",\"userAgent\":\"Probe/1\"}]}");
                String range = "?from=" + Instant.ofEpochMilli(now / 60_000 * 60_000) + "&to=" + Instant.ofEpochMilli(now / 60_000 * 60_000 + 60_000);
                while (!get("/v1/ads/" + ad + "/clicks" + range).contains("\"clicks\":1") && System.nanoTime() - start < 30_000_000_000L) Thread.sleep(20);
                double ms = (System.nanoTime() - start) / 1e6;
                visible.add(ms);
                if (ms < 1_000) Thread.sleep((long) (1_000 - ms));
            } catch (Exception e) {
                System.err.println("probe: " + e);
            }
        }
    }

    static long billed(String run, long from) throws Exception {
        String answer = get("/v1/top?limit=1000&from=" + Instant.ofEpochMilli(from) + "&to=" + Instant.ofEpochMilli(from + 600_000));
        long sum = 0;
        for (String part : answer.split("\\{")) {
            if (!part.contains("\"adId\":\"" + run + ".")) continue;
            String n = part.substring(part.indexOf("\"clicks\":") + 9);
            sum += Long.parseLong(n.substring(0, n.indexOf(',')));
        }
        return sum;
    }

    static HttpResponse<String> post(String body) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(COLLECTOR + "/v1/clicks")).timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json").header("X-Api-Key", PARTNER)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    static String get(String path) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(REPORT + path)).timeout(Duration.ofSeconds(30)).header("X-Api-Key", OPERATOR).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    static String percentiles(Queue<Double> values, String unit) {
        List<Double> v = values.stream().sorted().toList();
        if (v.isEmpty()) return "nothing measured";
        return "p50 %.0f %s   p95 %.0f %s   p99 %.0f %s   worst %.0f %s".formatted(at(v, 0.5), unit, at(v, 0.95), unit, at(v, 0.99), unit, v.getLast(), unit);
    }

    static double at(List<Double> sorted, double q) {
        return sorted.get((int) Math.min(sorted.size() - 1, Math.floor(q * sorted.size())));
    }
}
