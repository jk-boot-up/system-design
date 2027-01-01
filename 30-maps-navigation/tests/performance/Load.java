import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;

/**
 * The load test: java tests/performance/Load.java [seconds per part] [routes per second,...]
 *
 * Requests are sent at a fixed rate, whatever the answers do, and a delay counts from the moment a request should have been sent. A test that waits
 * for each answer before asking again would hide exactly the slow moments. Parts: routes at rising rates, tiles, positions.
 */
public class Load {
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(java.time.Duration.ofSeconds(3)).build();
    static final String[] NODES = {"http://localhost:22081", "http://localhost:22082"};
    static final Random RANDOM = new Random(42);

    interface Requests { HttpRequest make(int i); }

    public static void main(String[] a) throws Exception {
        int seconds = a.length > 0 ? Integer.parseInt(a[0]) : 12;
        int[] rates = a.length > 1 ? Arrays.stream(a[1].split(",")).mapToInt(Integer::parseInt).toArray() : new int[] {200, 500, 1000};
        String map = HTTP.send(HttpRequest.newBuilder(URI.create(NODES[0] + "/api/v1/map")).build(), HttpResponse.BodyHandlers.ofString()).body();
        String edition = find(map, "\"edition\":\"([^\"]+)\"").getFirst();
        double[] box = Arrays.stream(find(map, "\"bounds\":\\[([^\\]]+)\\]").getFirst().split(",")).mapToDouble(Double::parseDouble).toArray();
        System.out.printf("%s, %d processors%n%-28s %8s %8s %8s %8s %8s %8s %8s%n", edition, Runtime.getRuntime().availableProcessors(), "part", "sent/s", "ok/s", "errors", "p50 ms", "p95 ms", "p99 ms", "max ms");
        Requests routes = i -> get(NODES[i & 1] + "/api/v1/routes?from=" + point(box) + "&to=" + point(box));
        run("warm-up", routes, 100, 8);
        for (int r : rates) run("routes, whole city", routes, r, seconds);
        Requests tiles = i -> { int z = 13 + RANDOM.nextInt(4); double lat = within(box[0], box[2]), lon = within(box[1], box[3]);
            double s = Math.sin(Math.toRadians(lat)); int x = (int) ((lon + 180) / 360 * (1 << z)), y = (int) ((0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * (1 << z));
            return get(NODES[i & 1] + "/tiles/" + edition + "/" + z + "/" + x + "/" + y + ".mvt"); };
        run("tiles, all zooms", tiles, 1500, seconds);
        // One request carries a position of each of 50 vehicles that drive steadily east: the matcher has real work with them.
        Requests positions = i -> { long now = System.currentTimeMillis(); int group = i % 40; StringBuilder b = new StringBuilder("{\"reports\":[");
            for (int v = 0; v < 50; v++) { double t = (i / 40) * 0.0002; b.append(v == 0 ? "" : ",").append("{\"vehicleId\":\"load-vehicle-").append(group * 50 + v).append("\",\"positions\":[{\"lat\":").append(box[0] + (box[2] - box[0]) * (0.2 + 0.6 * ((group * 50 + v) / 2000.0))).append(",\"lon\":").append(box[1] + 0.05 + t).append(",\"atMillis\":").append(now).append("}]}"); }
            return HttpRequest.newBuilder(URI.create("http://localhost:22083/api/v1/positions")).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(b.append("]}").toString())).build(); };
        run("positions, 50 per request", positions, 20, seconds);
    }

    static double within(double a, double b) { return a + (b - a) * (0.08 + 0.84 * RANDOM.nextDouble()); }
    static String point(double[] box) { return within(box[0], box[2]) + "," + within(box[1], box[3]); }
    static HttpRequest get(String u) { return HttpRequest.newBuilder(URI.create(u)).timeout(java.time.Duration.ofSeconds(10)).build(); }
    static List<String> find(String s, String p) { List<String> l = new ArrayList<>(); Matcher m = Pattern.compile(p).matcher(s); while (m.find()) l.add(m.group(1)); return l; }

    static void run(String name, Requests requests, int rate, int seconds) throws Exception {
        int n = rate * seconds;
        double[] ms = new double[n];
        AtomicInteger ok = new AtomicInteger(), bad = new AtomicInteger();
        CountDownLatch left = new CountDownLatch(n);
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            long due = start + i * 1_000_000_000L / rate, wait = due - System.nanoTime();
            if (wait > 0) TimeUnit.NANOSECONDS.sleep(wait);
            int k = i;
            HTTP.sendAsync(requests.make(i), HttpResponse.BodyHandlers.ofByteArray()).whenComplete((r, e) -> {
                ms[k] = (System.nanoTime() - due) / 1e6;
                // Points in the lake have no road near them; saying so is a correct answer.
                if (e == null && (r.statusCode() < 300 || r.statusCode() == 422)) ok.incrementAndGet(); else bad.incrementAndGet();
                left.countDown();
            });
        }
        left.await(30, TimeUnit.SECONDS);
        double took = (System.nanoTime() - start) / 1e9;
        Arrays.sort(ms);
        System.out.printf("%-28s %8d %8.0f %8d %8.1f %8.1f %8.1f %8.1f%n", name, rate, ok.get() / took, bad.get(), ms[n / 2], ms[n * 95 / 100], ms[n * 99 / 100], ms[n - 1]);
    }
}
