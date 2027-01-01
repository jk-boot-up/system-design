import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Load for the running stack, without anything to install:  ./run.sh load [requests per second] [seconds per part] [how many times more at the end]
 *
 * Requests start on a fixed timetable, whether or not earlier ones have been answered, and each time is measured from the moment the request was due. A
 * generator that waits for answers would slow down together with the system and hide exactly the delays we want to see.
 */
public class LoadTest {
    static final String ROOT = System.getProperty("root", "http://localhost:21700");
    static final String LEAVES = System.getProperty("leaves", "http://localhost:21710,http://localhost:21711,http://localhost:21712,http://localhost:21713");
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).executor(Executors.newVirtualThreadPerTaskExecutor()).build();
    static final String[] TOPICS = {"lantern wick glass flame oil", "harbour crane tide anchor ferry", "telescope mirror lens orbit comet", "bakery oven dough crust yeast", "bicycle chain pedal brake gear",
        "violin bow rosin varnish peg", "glacier moraine crevasse ice valley", "coffee bean roast grinder crema", "volcano lava ash magma vent", "library shelf manuscript archive folio"};
    static final String[] COMMON = {"the", "old", "village", "in", "morning", "quiet"};

    record Result(long due, double ms, int status, boolean partial, int hedges, boolean cached) { }

    public static void main(String[] args) throws Exception {
        int rate = args.length > 0 ? Integer.parseInt(args[0]) : 100, seconds = args.length > 1 ? Integer.parseInt(args[1]) : 15;
        faults(0, 0);
        part("warm-up (not counted)", rate, 20, "&cache=false");
        part("warm-up (not counted)", rate * 2, 20, "&cache=false");      // the virtual machines translate their code during this time
        System.out.printf("%-34s %8s %8s %8s %8s %8s %8s %8s %8s %8s%n", "", "asked/s", "done/s", "p50", "p95", "p99", "max", "refused", "failed", "partial");
        part("normal, no cache", rate, seconds, "&cache=false");
        faults(150, 0.05);
        part("1 in 20 stalls 150 ms, no hedging", rate, seconds, "&cache=false&hedge=false");
        part("1 in 20 stalls 150 ms, hedging", rate, seconds, "&cache=false&hedge=true");
        faults(0, 0);
        part("normal, with cache", rate * 4, seconds, "");
        if (args.length > 2) for (int r = rate * 2; r <= rate * Integer.parseInt(args[2]); r *= 2) part("no cache, " + r + " per second", r, seconds, "&cache=false");
    }

    static void part(String name, int rate, int seconds, String more) throws Exception {
        SplittableRandom random = new SplittableRandom(99);       // the same queries in every part
        int n = rate * seconds;
        List<Result> results = new ArrayList<>(n);
        AtomicInteger open = new AtomicInteger();
        long start = System.nanoTime() + 50_000_000L;
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < n; i++) {
                long due = start + i * 1_000_000_000L / rate;
                String q = query(random);
                long wait = due - System.nanoTime();
                if (wait > 0) Thread.sleep(Duration.ofNanos(wait));
                open.incrementAndGet();
                threads.submit(() -> { Result r = ask(q, more, due); synchronized (results) { results.add(r); } open.decrementAndGet(); });
            }
        }
        double took = (System.nanoTime() - start) / 1e9;
        double[] ms = results.stream().filter(r -> r.status == 200).mapToDouble(Result::ms).sorted().toArray();
        if (name.startsWith("warm-up")) return;
        System.out.printf("%-34s %8d %8.0f %8.1f %8.1f %8.1f %8.1f %8d %8d %8d   hedges %.1f%%, cached %.0f%%%n", name, rate, ms.length / took, at(ms, 0.5), at(ms, 0.95), at(ms, 0.99), at(ms, 1),
                results.stream().filter(r -> r.status == 503).count(), results.stream().filter(r -> r.status != 200 && r.status != 503).count(), results.stream().filter(Result::partial).count(),
                100.0 * results.stream().mapToInt(Result::hedges).sum() / (2.0 * n), 100.0 * results.stream().filter(Result::cached).count() / n);
        // When a run has refusals it matters whether they are spread out or come from one bad moment.
        int[] bad = new int[seconds + 1];
        for (Result r : results) if (r.status != 200) bad[(int) Math.clamp((r.due - start) / 1_000_000_000L, 0, seconds)]++;
        if (ms.length < n) System.out.println("    not answered, second by second: " + java.util.Arrays.toString(bad));
    }

    static double at(double[] sorted, double share) { return sorted.length == 0 ? Double.NaN : sorted[(int) Math.min(sorted.length - 1, Math.ceil(share * sorted.length) - 1)]; }

    /** One to four words of a topic, half of them with a very common word, a few as "any word" searches. */
    static String query(SplittableRandom r) {
        String[] t = TOPICS[r.nextInt(TOPICS.length)].split(" ");
        List<String> words = new ArrayList<>();
        for (int i = 1 + r.nextInt(3); i > 0; i--) words.add(t[r.nextInt(t.length)]);
        if (r.nextBoolean()) words.add(COMMON[r.nextInt(COMMON.length)]);
        return URLEncoder.encode(String.join(" ", words), StandardCharsets.UTF_8) + (r.nextInt(3) == 0 ? "&mode=any" : "");
    }

    static Result ask(String q, String more, long due) {
        try {
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(ROOT + "/v1/search?q=" + q + more)).timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
            String b = r.body();
            int h = b.indexOf("\"hedges\":");
            return new Result(due, (System.nanoTime() - due) / 1e6, r.statusCode(), b.contains("\"partial\":true"), h < 0 ? 0 : b.charAt(h + 9) - '0', b.contains("\"cached\":true"));
        } catch (Exception e) {
            return new Result(due, (System.nanoTime() - due) / 1e6, 0, false, 0, false);
        }
    }

    static void faults(int delayMs, double probability) throws Exception {
        for (String leaf : LEAVES.split(","))
            HTTP.send(HttpRequest.newBuilder(URI.create(leaf + "/internal/fault")).header("Content-Type", "application/json").header("X-Internal-Token", "local-development-internal-token")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"delayMs\":" + delayMs + ",\"probability\":" + probability + "}")).build(), HttpResponse.BodyHandlers.discarding());
    }
}
