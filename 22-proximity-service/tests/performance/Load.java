import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Load for both services, without a tool to install.
 *   java Load.java places  http://localhost:21200,http://localhost:21201 32 25      nodes, people asking at once, seconds
 *   java Load.java places  http://localhost:21200,http://localhost:21201 32 15 count      the same, and each wants to know how many there are
 *   java Load.java friends http://localhost:21210,http://localhost:21211 1000 10 25 nodes, phones, friends of each, seconds
 */
public class Load {
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).build();

    /** Latencies in microseconds, sorted when read. */
    static final class Times {
        final long[] all = new long[4_000_000];
        final AtomicInteger n = new AtomicInteger();
        void add(long nanos) { int i = n.getAndIncrement(); if (i < all.length) all[i] = nanos / 1_000; }
        String text() {
            int size = Math.min(n.get(), all.length);
            if (size == 0) return "nothing measured";
            long[] s = Arrays.copyOf(all, size);
            Arrays.sort(s);
            return String.format(Locale.ROOT, "p50 %.1f ms, p95 %.1f ms, p99 %.1f ms, max %.1f ms", s[size / 2] / 1e3, s[(int) (size * .95)] / 1e3, s[(int) (size * .99)] / 1e3, s[size - 1] / 1e3);
        }
    }

    static HttpResponse<String> call(String method, String url, String token, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json")
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static void must(HttpResponse<String> r) { if (r.statusCode() >= 300) throw new IllegalStateException(r.uri() + " answered " + r.statusCode() + " " + r.body()); }

    public static void main(String[] a) throws Exception {
        String[] nodes = a[1].split(",");
        if (a[0].equals("places")) places(nodes, Integer.parseInt(a[2]), Integer.parseInt(a[3]), a.length > 4); else friends(nodes, Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4]));
        System.exit(0);
    }

    /** Everybody asks, waits for the answer and asks again. Seven of ten questions come from the dense city, the rest from towns, sea and desert. */
    static void places(String[] nodes, int people, int seconds, boolean count) throws Exception {
        double[][] elsewhere = {{-33.4, 18.9}, {35.1, 136.2}, {41.3, -87.9}, {-16.8, 179.99}, {23.5, 12}};
        Times times = new Times();
        AtomicLong errors = new AtomicLong();
        for (int round = 0; round < 2; round++) {                         // a warm-up of 40 seconds: the cache fills, the virtual machine translates, then the measurement
            boolean measured = round == 1;
            long start = System.nanoTime(), end = start + (measured ? seconds : 40) * 1_000_000_000L;
            try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
                for (int p = 0; p < people; p++) {
                    int me = p + round * 1_000;
                    pool.submit(() -> {
                        Random r = new Random(me);
                        while (System.nanoTime() < end) {
                            double[] c = r.nextInt(10) < 7 ? new double[] {48.2, 11.6} : elsewhere[r.nextInt(elsewhere.length)];
                            double lat = c[0] + r.nextGaussian() * 0.03, lng = c[1] + r.nextGaussian() * 0.045;
                            if (lng > 180) lng -= 360;
                            String q = String.format(Locale.ROOT, "/api/v1/places/nearby?lat=%.4f&lng=%.4f&radius=%d%s", lat, lng, 300 + r.nextInt(2_700), (r.nextInt(3) == 0 ? "&category=cafe" : "") + (count ? "&count=true" : ""));
                            long t = System.nanoTime();
                            try {
                                int code = call("GET", nodes[r.nextInt(nodes.length)] + q, null, null).statusCode();
                                if (measured) { times.add(System.nanoTime() - t); if (code != 200) errors.incrementAndGet(); }
                            } catch (Exception e) { if (measured) errors.incrementAndGet(); }
                        }
                    });
                }
            }
            if (measured) System.out.printf(Locale.ROOT, "places%s: %d people at once, %d s, %,d searches, %,.0f a second, %d errors%n        %s%n", count ? " with count" : "", people, seconds, times.n.get(), times.n.get() / ((System.nanoTime() - start) / 1e9), errors.get(), times.text());
        }
    }

    /**
     * Groups in which everybody is a friend of everybody. Each phone walks 22 metres and says so once a second. The step number is hidden in the
     * latitude, so a phone that hears a position knows when it was said: the time runs from the friend's send to our receipt, on one clock.
     */
    static void friends(String[] nodes, int phones, int friends, int seconds) throws Exception {
        String run = Long.toString(System.nanoTime() / 1_000_000, 36);
        String[] name = new String[phones], token = new String[phones];
        Semaphore few = new Semaphore(24);
        AtomicLong failed = new AtomicLong();
        long setup = System.nanoTime();
        List<Future<?>> all = new ArrayList<>();
        int group = friends + 1;
        phones = phones / group * group;
        int count = phones;
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int p = 0; p < count; p++) {
                int me = p;
                name[me] = "p" + me + "-" + run;
                all.add(pool.submit(() -> {
                    few.acquire();
                    try {
                        String node = nodes[me % nodes.length];
                        token[me] = call("POST", node + "/api/v1/dev/token", null, "{\"user\":\"" + name[me] + "\"}").body().split("\"")[3];
                        must(call("PUT", node + "/api/v1/me/sharing", token[me], "{\"mode\":\"EXACT\"}"));
                        for (int g = me / group * group; g < me / group * group + group; g++) if (g != me) must(call("PUT", node + "/api/v1/friends/p" + g + "-" + run, token[me], null));
                    } finally { few.release(); }
                    return null;
                }));
            }
            for (Future<?> f : all) f.get();
        }
        System.out.printf(Locale.ROOT, "friends: prepared %d people with %d friends each in %.0f s%n", count, friends, (System.nanoTime() - setup) / 1e9);

        int steps = seconds + 10;
        AtomicLongArray said = new AtomicLongArray(count * steps);
        AtomicLong heard = new AtomicLong(), sent = new AtomicLong();
        long[] window = {Long.MAX_VALUE, Long.MAX_VALUE};
        Times times = new Times();
        WebSocket[] sockets = new WebSocket[count];
        for (int p = 0; p < count; p++) {
            int me = p;
            sockets[p] = HTTP.newWebSocketBuilder().buildAsync(URI.create(nodes[p % nodes.length].replace("http", "ws") + "/ws/friends"), new WebSocket.Listener() {
                final StringBuilder part = new StringBuilder();
                @Override public CompletionStage<?> onText(WebSocket s, CharSequence t, boolean last) {
                    part.append(t);
                    if (last) {
                        String m = part.toString();
                        part.setLength(0);
                        int u = m.indexOf("\"user\":\"p"), l = m.indexOf("\"lat\":");
                        if (l > 0 && u > 0) {
                            int who = Integer.parseInt(m.substring(u + 9, m.indexOf('-', u))), step = (int) Math.round((Double.parseDouble(m.substring(l + 6, m.indexOf(',', l))) - base(who, group)) / 2e-4);
                            long at = said.get(who * steps + step), now = System.nanoTime();
                            if (at >= window[0] && at < window[1]) { heard.incrementAndGet(); times.add(now - at); }
                        }
                    }
                    s.request(1);
                    return null;
                }
                @Override public CompletionStage<?> onClose(WebSocket s, int code, String why) { failed.incrementAndGet(); return null; }
            }).join();
            sockets[p].sendText("{\"type\":\"hello\",\"token\":\"" + token[p] + "\"}", true).join();
        }
        System.out.printf("friends: %d phones connected%n", count);
        Thread.sleep(3_000);
        long start = System.nanoTime();
        window[0] = start + 5_000_000_000L;                               // the first five seconds warm the nodes up
        window[1] = window[0] + seconds * 1_000_000_000L;
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int p = 0; p < count; p++) {
                int me = p;
                pool.submit(() -> {
                    long first = start + (long) ((me * 0.618034) % 1 * 1e9);    // spread over the second, as real phones are
                    for (int s = 0; s < seconds + 5; s++) {
                        long wait = first + s * 1_020_000_000L - System.nanoTime();      // a little over a second, so that the gate lets it pass
                        if (wait > 0) Thread.sleep(Duration.ofNanos(wait));
                        long now = System.nanoTime();
                        said.set(me * steps + s, now);
                        if (now >= window[0] && now < window[1]) sent.incrementAndGet();
                        sockets[me].sendText(String.format(Locale.ROOT, "{\"type\":\"position\",\"lat\":%.6f,\"lng\":11.600000}", base(me, group) + s * 2e-4), true).join();
                    }
                    return null;
                });
            }
        }
        Thread.sleep(3_000);
        System.out.printf(Locale.ROOT, "friends: %,d positions said, %,.0f a second; %,d of %,d expected sights heard, %,.0f a second; %d connections lost%n        from phone to phone: %s%n",
            sent.get(), sent.get() / (double) seconds, heard.get(), sent.get() * friends, heard.get() / (double) seconds, failed.get(), times.text());
    }

    static double base(int phone, int group) { return 20 + phone / group * 0.1; }
}
