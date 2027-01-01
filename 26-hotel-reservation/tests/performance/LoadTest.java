import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Load test without any library: java tests/performance/LoadTest.java [seconds per part]
 * Closed loop: each virtual guest sends the next request when the answer to the last one is there.
 */
public class LoadTest {
    static final String[] NODES = {"http://localhost:21681", "http://localhost:21682"};
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    static final String[] TOWNS = {"Port%20Alder", "Lindenau", "Saffron%20Bay", "Kitamori"};
    static final Pattern ID = Pattern.compile("\"id\":\"?([0-9a-f-]+)"), TOKEN = Pattern.compile("\"token\":\"([^\"]+)");

    record Answer(int status, String body) {}
    static final Map<String, ConcurrentLinkedQueue<Long>> TIMES = new ConcurrentHashMap<>();
    static final Map<String, AtomicInteger> CODES = new ConcurrentHashMap<>();

    static Answer send(String what, String method, String url, String token, String body, String key) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (key != null) b.header("Idempotency-Key", key);
        long t = System.nanoTime();
        var r = HTTP.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        if (what != null) {
            TIMES.computeIfAbsent(what, k -> new ConcurrentLinkedQueue<>()).add(System.nanoTime() - t);
            CODES.computeIfAbsent(what + " " + r.statusCode(), k -> new AtomicInteger()).incrementAndGet();
        }
        return new Answer(r.statusCode(), r.body());
    }

    static String find(Pattern p, String s) { Matcher m = p.matcher(s); if (!m.find()) throw new IllegalStateException(s); return m.group(1); }
    static String token(String name, String role) throws Exception { return find(TOKEN, send(null, "POST", NODES[0] + "/api/v1/dev/token", null, "{\"name\":\"" + name + "\",\"role\":\"" + role + "\"}", null).body()); }
    interface Guest { void act(Random r, String node, String token) throws Exception; }

    static void part(String name, int guests, int seconds, Guest g) throws Exception {
        TIMES.clear();
        CODES.clear();
        AtomicInteger errors = new AtomicInteger();
        long end = System.nanoTime() + seconds * 1_000_000_000L, begin = System.nanoTime();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < guests; i++) {
                int n = i;
                pool.submit(() -> {
                    Random r = new Random(n);
                    while (System.nanoTime() < end) {
                        try { g.act(r, NODES[r.nextInt(2)], token("load" + UUID.randomUUID(), "GUEST")); } catch (Exception e) { if (errors.incrementAndGet() == 1) System.out.println("  " + e); }
                    }
                });
            }
        }
        double took = (System.nanoTime() - begin) / 1e9;
        System.out.printf("%n%s: %d guests, %.0f s, %d failed%n", name, guests, took, errors.get());
        TIMES.forEach((what, q) -> {
            long[] t = q.stream().mapToLong(Long::longValue).sorted().toArray();
            System.out.printf("  %-22s %7.0f/s   p50 %6.1f ms   p95 %6.1f ms   p99 %6.1f ms   (%d)%n", what, t.length / took, t[t.length / 2] / 1e6, t[(int) (t.length * .95)] / 1e6, t[(int) (t.length * .99)] / 1e6, t.length);
        });
        System.out.println("  answers: " + new java.util.TreeMap<>(CODES));
    }

    static String stay(long type, LocalDate in, int nights) { return "{\"roomTypeId\":" + type + ",\"checkIn\":\"" + in + "\",\"checkOut\":\"" + in.plusDays(nights) + "\",\"guests\":2}"; }

    static void search(Random r, String node) throws Exception {
        LocalDate in = LocalDate.now().plusDays(5 + r.nextInt(120));
        send("search", "GET", node + "/api/v1/search?city=" + TOWNS[r.nextInt(4)] + "&checkIn=" + in + "&checkOut=" + in.plusDays(1 + r.nextInt(4)), null, null, null);
    }

    static void book(Random r, String node, String token, long type, LocalDate in, int nights) throws Exception {
        Answer h = send("hold", "POST", node + "/api/v1/reservations", token, stay(type, in, nights), UUID.randomUUID().toString());
        if (h.status() == 201) send("pay", "POST", node + "/api/v1/reservations/" + find(ID, h.body()) + "/confirm", token, "{\"paymentToken\":\"pay_ok\"}", null);
    }

    public static void main(String[] args) throws Exception {
        int seconds = args.length > 0 ? Integer.parseInt(args[0]) : 12;
        String staff = token("load-desk", "STAFF");
        long hotel = Long.parseLong(find(ID, send(null, "POST", NODES[0] + "/api/v1/staff/hotels", staff, "{\"name\":\"Load " + UUID.randomUUID() + "\",\"city\":\"Loadtown\",\"zone\":\"Europe/Berlin\",\"currency\":\"EUR\"}", null).body()));
        List<Long> types = new ArrayList<>();
        for (int i = 0; i < 20; i++) types.add(Long.parseLong(find(ID, send(null, "POST", NODES[0] + "/api/v1/staff/hotels/" + hotel + "/room-types", staff, "{\"name\":\"Type " + i + "\",\"sleeps\":2,\"rooms\":2000,\"basePriceCents\":10000}", null).body())));
        part("warm-up (not counted)", 16, 8, (r, n, t) -> { search(r, n); book(r, n, t, types.get(r.nextInt(20)), LocalDate.now().plusDays(5 + r.nextInt(100)), 2); });
        part("searching only", 32, seconds, (r, n, t) -> { for (int i = 0; i < 50; i++) search(r, n); });
        part("booking, spread over 20 room types and 100 nights", 32, seconds, (r, n, t) -> book(r, n, t, types.get(r.nextInt(20)), LocalDate.now().plusDays(5 + r.nextInt(100)), 1 + r.nextInt(4)));
        part("booking, everybody wants the same two nights", 32, seconds, (r, n, t) -> book(r, n, t, types.get(0), LocalDate.now().plusDays(120), 2));
        part("a usual mix, 50 searches for one booking", 32, seconds, (r, n, t) -> { for (int i = 0; i < 50; i++) search(r, n); book(r, n, t, types.get(r.nextInt(20)), LocalDate.now().plusDays(5 + r.nextInt(100)), 1 + r.nextInt(4)); });
        System.out.println("\nstrategies on one node, 8 at a time, inside the service (no HTTP)");
        for (String shape : new String[] {"\"rooms\":1000000,\"racers\":3000,\"nights\":3", "\"rooms\":100,\"racers\":3000,\"nights\":3"})
            for (String s : new String[] {"PESSIMISTIC", "OPTIMISTIC", "CONDITIONAL"})
                System.out.println("  " + send(null, "POST", NODES[0] + "/api/v1/dev/race", null, "{\"strategy\":\"" + s + "\"," + shape + "}", null).body());
        System.out.println("\n" + send(null, "GET", NODES[0] + "/api/v1/staff/consistency", staff, null, null).body());
    }
}
