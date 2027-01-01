import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Load on the compose stack: shoppers who pay (authorization and capture), some who press twice, some who get a refund, some who look.
 * Closed loop: every shopper waits for the answer before the next step. Afterwards the books are compared with the provider's.
 *
 *   java tests/performance/PaymentLoad.java [shoppers=32] [seconds=60]
 */
public class PaymentLoad {
    static final String[] NODES = {"http://localhost:20481", "http://localhost:20482"};
    static final String PROVIDER = "http://localhost:20490", OPERATOR = System.getenv().getOrDefault("PAYMENT_OPERATOR_KEY", "local-operator-key-0123456789");
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    static final Map<String, List<Long>> TIMES = new ConcurrentHashMap<>();
    static final Map<String, LongAdder> CODES = new ConcurrentHashMap<>();
    static final AtomicLong next = new AtomicLong();

    record Reply(int code, String body) {}

    static Reply call(String what, String method, String url, String bearer, String body, String key) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json").header("Authorization", "Bearer " + bearer);
        if (key != null) b.header("Idempotency-Key", key);
        long start = System.nanoTime();
        var r = HTTP.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        if (what != null) {
            TIMES.computeIfAbsent(what, _ -> java.util.Collections.synchronizedList(new ArrayList<>())).add(System.nanoTime() - start);
            CODES.computeIfAbsent(what + " " + r.statusCode(), _ -> new LongAdder()).increment();
        }
        return new Reply(r.statusCode(), r.body());
    }
    static String field(String json, String name) { Matcher m = Pattern.compile("\"" + name + "\":\"?([^\",}]*)").matcher(json); return m.find() ? m.group(1) : ""; }
    static String node() { return NODES[(int) (next.getAndIncrement() % NODES.length)]; }

    public static void main(String[] a) throws Exception {
        int shoppers = a.length > 0 ? Integer.parseInt(a[0]) : 32, seconds = a.length > 1 ? Integer.parseInt(a[1]) : 60;
        List<String> merchants = new ArrayList<>(), tokens = new ArrayList<>();
        for (int i = 0; i < 20; i++) merchants.add(field(call(null, "POST", NODES[0] + "/v1/operator/merchants", OPERATOR, "{\"name\":\"load " + i + "\"}", null).body(), "apiKey"));
        for (int i = 0; i < 200; i++) tokens.add(field(call(null, "POST", PROVIDER + "/v1/tokens", "x", "{\"number\":\"4242424242424242\"}", null).body(), "token"));
        System.out.println("warming up for 30 s");
        round(shoppers, 30, merchants, tokens);
        TIMES.clear(); CODES.clear();
        System.out.printf("measuring: %d shoppers, %d s%n", shoppers, seconds);
        double took = round(shoppers, seconds, merchants, tokens);

        long all = 0;
        System.out.printf("%-22s %8s %8s %9s %9s %9s%n", "request", "count", "per s", "p50 ms", "p95 ms", "p99 ms");
        for (var e : new TreeMap<>(TIMES).entrySet()) {
            long[] t = e.getValue().stream().mapToLong(Long::longValue).sorted().toArray();
            all += t.length;
            System.out.printf("%-22s %8d %8.1f %9.1f %9.1f %9.1f%n", e.getKey(), t.length, t.length / took, at(t, .5), at(t, .95), at(t, .99));
        }
        System.out.printf("%-22s %8d %8.1f%n", "all", all, all / took);
        System.out.println("answers: " + new TreeMap<>(CODES));

        // Nothing may be left open, and both sides must agree to the cent.
        String waiting = "";
        for (int i = 0; i < 60; i++) {
            waiting = call(null, "GET", NODES[0] + "/v1/operator/waiting", OPERATOR, null, null).body();
            if (field(waiting, "pending").equals("0") && field(waiting, "outboxAgeMs").equals("0")) { System.out.println("no operation and no event is waiting, " + i + " s after the end"); break; }
            Thread.sleep(1000);
        }
        String audit = call(null, "GET", NODES[0] + "/v1/operator/audit", OPERATOR, null, null).body();
        System.out.println("audit " + (audit.startsWith("{\"ok\":true") ? "ok" : "FAILED: " + audit));
        System.out.println("provider: " + call(null, "GET", PROVIDER + "/sim/totals", "x", null, null).body());
        if (!audit.startsWith("{\"ok\":true") || !field(waiting, "pending").equals("0")) System.exit(1);
    }

    static double at(long[] t, double p) { return t[(int) Math.min(t.length - 1, t.length * p)] / 1e6; }

    static double round(int shoppers, int seconds, List<String> merchants, List<String> tokens) throws Exception {
        long start = System.nanoTime(), end = start + seconds * 1_000_000_000L;
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int s = 0; s < shoppers; s++) threads.submit(() -> {
                var random = ThreadLocalRandom.current();
                while (System.nanoTime() < end) {
                    try {
                        String merchant = merchants.get(random.nextInt(merchants.size())), key = UUID.randomUUID().toString();
                        String order = "{\"orderId\":\"load\",\"amount\":" + random.nextInt(500, 20_000) + ",\"currency\":\"EUR\",\"cardToken\":\"" + tokens.get(random.nextInt(tokens.size())) + "\"}";
                        Reply paid = call("pay", "POST", node() + "/v1/payments", merchant, order, key);
                        if (paid.code() >= 300) continue;                       // refused: this shopper comes back as a new one
                        String id = field(paid.body(), "id");
                        int dice = random.nextInt(100);
                        if (dice < 5) call("pay, pressed again", "POST", node() + "/v1/payments", merchant, order, key);
                        else if (dice < 15 && paid.code() == 201) call("refund", "POST", node() + "/v1/payments/" + id + "/refunds", merchant, "{\"amount\":100}", UUID.randomUUID().toString());
                        else if (dice < 65) call("read", "GET", node() + "/v1/payments/" + id, merchant, null, null);
                    } catch (Exception e) { CODES.computeIfAbsent("error " + e.getClass().getSimpleName(), _ -> new LongAdder()).increment(); }
                }
            });
        }
        return (System.nanoTime() - start) / 1e9;
    }
}
