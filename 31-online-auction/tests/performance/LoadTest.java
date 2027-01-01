import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Load for the running stack, without any tool to install:
 *   ./run.sh load does all of this:
 *   hot 200 20        200 bidders on ONE auction for 20 seconds
 *   spread 200 20     the same bidders on 500 auctions
 *   viewers 1000 15   1000 viewers of one auction, five bids a second
 * Bidders are a closed loop: each sends the next bid when the last one is answered, so the rate shows what the system can take.
 */
public class LoadTest {
    static final String[] NODES = System.getProperty("nodes", "http://localhost:22181,http://localhost:22182").split(",");
    static final String[] PHASES = {"lock", "decide", "write", "commit"};
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    static final Pattern MINIMUM = Pattern.compile("\"minimumBid\":(\\d+)"), ID = Pattern.compile("\"id\":(\\d+)"), SEQ = Pattern.compile("\"seq\":(\\d+)");

    public static void main(String[] a) throws Exception {
        int people = Integer.parseInt(a[1]), seconds = Integer.parseInt(a[2]);
        switch (a[0]) {
            case "hot" -> bids("one hot auction", 1, people, seconds);
            case "spread" -> bids("500 auctions", 500, people, seconds);
            case "viewers" -> viewers(people, seconds);
            default -> throw new IllegalArgumentException(a[0]);
        }
    }

    static void bids(String name, int auctions, int bidders, int seconds) throws Exception {
        String seller = token("load-seller");
        long[] ids = new long[auctions];
        for (int i = 0; i < auctions; i++) ids[i] = create(seller);
        var tokens = new ArrayList<String>();
        for (int i = 0; i < bidders; i++) tokens.add(token("load-" + i));
        var minimum = new AtomicLong[auctions];
        for (int i = 0; i < auctions; i++) minimum[i] = new AtomicLong(1000);
        var accepted = new ConcurrentLinkedQueue<Long>();
        var refused = new ConcurrentLinkedQueue<Long>();
        var errors = new AtomicInteger();
        long warm = System.nanoTime() + 20_000_000_000L, end = warm + seconds * 1_000_000_000L;
        double[] before, after;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int b = 0; b < bidders; b++) {
                int me = b;
                pool.execute(() -> {
                    var random = ThreadLocalRandom.current();
                    while (System.nanoTime() < end) {
                        int n = random.nextInt(auctions);
                        long max = minimum[n].get() + random.nextInt(100_000);
                        long t = System.nanoTime();
                        try {
                            var r = bid(NODES[me % 2], ids[n], tokens.get(me), max);
                            long took = System.nanoTime() - t;
                            Matcher m = MINIMUM.matcher(r.body());
                            if (m.find()) { long seen = Long.parseLong(m.group(1)); minimum[n].accumulateAndGet(seen, Math::max); }
                            if (t < warm) continue;
                            if (r.statusCode() == 201) accepted.add(took); else if (r.statusCode() == 409) refused.add(took); else errors.incrementAndGet();
                        } catch (Exception e) { if (t >= warm) errors.incrementAndGet(); }
                    }
                });
            }
            Thread.sleep(Math.max(0, (warm - System.nanoTime()) / 1_000_000));
            before = counters();
            Thread.sleep(Math.max(0, (end - System.nanoTime()) / 1_000_000));
            after = counters();
        }
        double transactions = (after[0] - before[0]) / seconds, decided = (after[1] - before[1]) / seconds, early = (after[2] - before[2]) / seconds;
        System.out.printf("%s, %d bidders, %d s after 20 s of warming up%n", name, bidders, seconds);
        System.out.printf("  accepted %6.0f/s  %s%n", accepted.size() / (double) seconds, percentiles(accepted));
        System.out.printf("  refused  %6.0f/s  %s%n", refused.size() / (double) seconds, percentiles(refused));
        // Most bids of a hot auction are refused by the rules: only a few of those who saw the same price can still raise it.
        // So the strength of the ordering is the number of bids decided under the lock, accepted or not.
        System.out.printf("  decided under the lock %.0f/s in %.0f transactions/s = %.1f bids each; refused early, without the lock %.0f/s; errors %d%n",
            decided, transactions, decided / Math.max(0.01, transactions), early, errors.get());
        double per = 1000 / Math.max(1, after[0] - before[0]);
        System.out.printf("  one transaction: wait for a connection and the row %.1f ms, read and decide %.1f ms, write %.1f ms, commit %.1f ms%n",
            (after[3] - before[3]) * per, (after[4] - before[4]) * per, (after[5] - before[5]) * per, (after[6] - before[6]) * per);
        if (auctions == 1) System.out.println("  end state " + HTTP.send(HttpRequest.newBuilder(URI.create(NODES[0] + "/v1/auctions/" + ids[0])).build(), HttpResponse.BodyHandlers.ofString()).body());
    }

    static void viewers(int count, int seconds) throws Exception {
        long id = create(token("load-seller"));
        var ready = new CountDownLatch(count);
        var sentAt = new ConcurrentHashMap<Long, Long>();
        var delays = new ConcurrentLinkedQueue<Long>();
        var lost = new AtomicInteger();
        var sawTheLast = new AtomicInteger();
        int bids = seconds * 5;
        var streams = Executors.newVirtualThreadPerTaskExecutor();
        for (int i = 0; i < count; i++) {
            String node = NODES[i % 2];
            streams.execute(() -> {
                boolean first = true;
                try {
                    var r = HTTP.send(HttpRequest.newBuilder(URI.create(node + "/v1/auctions/" + id + "/live")).build(), HttpResponse.BodyHandlers.ofInputStream());
                    try (var in = new BufferedReader(new InputStreamReader(r.body()))) {
                        for (String l; (l = in.readLine()) != null; ) {
                            if (!l.startsWith("id: ")) continue;
                            long now = System.nanoTime();
                            if (first) { first = false; ready.countDown(); continue; }
                            long number = Long.parseLong(l.substring(4));
                            if (number == bids) sawTheLast.incrementAndGet();
                            Long t = sentAt.get(number);
                            if (t != null) delays.add(now - t);
                        }
                    }
                } catch (Exception e) { lost.incrementAndGet(); }
                if (first) ready.countDown();
            });
            if (i % 50 == 49) Thread.sleep(50);
        }
        ready.await();
        System.out.printf("%d viewers connected, %d failed%n", count - lost.get(), lost.get());
        String[] two = {token("load-a"), token("load-b")};
        long max = 1000;
        for (int i = 0; i < bids; i++) {
            max += 50_000;
            sentAt.put((long) i + 1, System.nanoTime());                // the only bidder, so the number of the bid is known before it is sent
            var r = bid(NODES[i % 2], id, two[i % 2], max);
            Matcher m = SEQ.matcher(r.body());
            if (r.statusCode() != 201 || !m.find() || Long.parseLong(m.group(1)) != i + 1) throw new IllegalStateException(r.body());
            Thread.sleep(200);
        }
        Thread.sleep(1500);
        System.out.printf("  %d bids x %d viewers: %d of %d states were sent on their own, the others merged into a newer one; %d of %d viewers saw the last one%n",
            bids, count, delays.size(), (long) bids * count, sawTheLast.get(), count);
        System.out.printf("  bid sent to event read: %s%n", percentiles(delays));
        System.exit(0);
    }

    static double[] counters() throws Exception {
        double[] sum = new double[7];
        for (String node : NODES) {
            for (String l : HTTP.send(HttpRequest.newBuilder(URI.create(node + "/actuator/prometheus")).build(), HttpResponse.BodyHandlers.ofString()).body().split("\n")) {
                if (l.startsWith("auction_bid_batch_size_count")) sum[0] += Double.parseDouble(l.substring(l.lastIndexOf(' ')));
                for (int i = 0; i < PHASES.length; i++) {
                    if (l.startsWith("auction_bid_batch_time_seconds_sum") && l.contains("\"" + PHASES[i] + "\"")) sum[3 + i] += Double.parseDouble(l.substring(l.lastIndexOf(' ')));
                }
                if (l.startsWith("auction_bid_refused_early_total")) sum[2] += Double.parseDouble(l.substring(l.lastIndexOf(' ')));
                if (l.startsWith("auction_bid_batch_size_sum")) sum[1] += Double.parseDouble(l.substring(l.lastIndexOf(' ')));
            }
        }
        return sum;
    }

    static String percentiles(Iterable<Long> nanos) {
        List<Long> l = new ArrayList<>();
        nanos.forEach(l::add);
        long[] s = l.stream().mapToLong(Long::longValue).toArray();
        if (s.length == 0) return "none";
        Arrays.sort(s);
        return String.format("p50 %.1f ms  p95 %.1f ms  p99 %.1f ms", s[s.length / 2] / 1e6, s[(int) (s.length * 0.95)] / 1e6, s[(int) (s.length * 0.99)] / 1e6);
    }

    static HttpResponse<String> post(String url, String token, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
            .header("Idempotency-Key", UUID.randomUUID().toString()).POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static HttpResponse<String> bid(String node, long auction, String token, long max) throws Exception {
        return post(node + "/v1/auctions/" + auction + "/bids", token, "{\"maxAmount\":" + max + "}");
    }

    static String token(String user) throws Exception {
        String body = post(NODES[0] + "/v1/dev/tokens", null, "{\"user\":\"" + user + "\"}").body();
        return body.substring(body.indexOf(':') + 2, body.lastIndexOf('"'));
    }

    static long create(String seller) throws Exception {
        String body = post(NODES[0] + "/v1/auctions", seller, "{\"title\":\"Load\",\"startPrice\":1000,\"durationSeconds\":86400}").body();
        Matcher m = ID.matcher(body);
        if (!m.find()) throw new IllegalStateException(body);
        return Long.parseLong(m.group(1));
    }
}
