import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Mara is connected to one node, Ilo to the other. They become friends, walk, change the precision of the position and end the friendship. Prints what
 * each phone hears and stops with an error when something expected does not come.
 *   java tests/e2e/TwoPhones.java http://localhost:21210 http://localhost:21211
 */
public class TwoPhones {
    static final HttpClient HTTP = HttpClient.newHttpClient();

    static String call(String method, String url, String token, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json").method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        var r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() >= 300) throw new IllegalStateException(method + " " + url + " answered " + r.statusCode() + " " + r.body());
        return r.body();
    }

    static class Phone implements WebSocket.Listener {
        final String name;
        final LinkedBlockingQueue<String> heard = new LinkedBlockingQueue<>();
        final StringBuilder part = new StringBuilder();
        final WebSocket socket;

        Phone(String name, String node, String token) throws Exception {
            this.name = name;
            socket = HTTP.newWebSocketBuilder().buildAsync(URI.create(node.replace("http", "ws") + "/ws/friends"), this).join();
            socket.sendText("{\"type\":\"hello\",\"token\":\"" + token + "\"}", true).join();
            hears("the welcome", m -> m.contains("\"welcome\""));
        }

        void walksTo(double lat, double lng) throws Exception {
            socket.sendText("{\"type\":\"position\",\"lat\":" + lat + ",\"lng\":" + lng + "}", true).join();
            Thread.sleep(1_100);                                          // the node takes one position a second
        }

        @Override public CompletionStage<?> onText(WebSocket s, CharSequence t, boolean last) {
            part.append(t);
            if (last) { heard.add(part.toString()); part.setLength(0); }
            s.request(1);
            return null;
        }

        void hears(String what, Predicate<String> test) throws Exception {
            for (long end = System.nanoTime() + 10_000_000_000L; System.nanoTime() < end; ) {
                String m = heard.poll(200, TimeUnit.MILLISECONDS);
                if (m == null) continue;
                System.out.println("  " + name + " hears " + m);
                if (test.test(m)) return;
            }
            System.err.println("FAIL: " + name + " did not hear " + what);
            System.exit(1);
        }
    }

    public static void main(String[] a) throws Exception {
        String one = a[0], two = a[1], run = Long.toString(System.nanoTime(), 36), mara = "mara-" + run, ilo = "ilo-" + run;
        String mt = call("POST", one + "/api/v1/dev/token", null, "{\"user\":\"" + mara + "\"}").split("\"")[3], it = call("POST", two + "/api/v1/dev/token", null, "{\"user\":\"" + ilo + "\"}").split("\"")[3];
        System.out.println("Mara asks: " + call("PUT", one + "/api/v1/friends/" + ilo, mt, null));
        System.out.println("Ilo agrees: " + call("PUT", two + "/api/v1/friends/" + mara, it, null));
        call("PUT", one + "/api/v1/me/sharing", mt, "{\"mode\":\"EXACT\"}");
        call("PUT", two + "/api/v1/me/sharing", it, "{\"mode\":\"EXACT\"}");
        Phone m = new Phone("Mara", one, mt), i = new Phone("Ilo", two, it);
        System.out.println("Both walk in the same city, connected to different nodes");
        i.walksTo(48.2000, 11.6000);
        m.walksTo(48.2100, 11.6000);
        i.hears("Mara nearby", x -> x.contains(mara) && x.contains("\"near\":true"));
        m.hears("Ilo nearby", x -> x.contains(ilo) && x.contains("\"near\":true"));
        System.out.println("Mara now shares only the cell of one kilometre she is in");
        call("PUT", one + "/api/v1/me/sharing", mt, "{\"mode\":\"APPROXIMATE\"}");
        i.hears("Mara hidden", x -> x.contains(mara) && x.contains("\"near\":false"));
        m.walksTo(48.2105, 11.6005);
        i.hears("Mara approximately", x -> x.contains(mara) && x.contains("\"approximate\":true"));
        System.out.println("Mara takes a train and leaves the circle of 5 kilometres");
        m.walksTo(48.4000, 11.6000);
        i.hears("Mara leaving", x -> x.contains(mara) && x.contains("\"near\":false"));
        m.walksTo(48.2050, 11.6000);
        i.hears("Mara back", x -> x.contains(mara) && x.contains("\"near\":true"));
        System.out.println("Mara ends the friendship on her node; Ilo's node must hide her");
        call("DELETE", one + "/api/v1/friends/" + ilo, mt, null);
        i.hears("Mara gone", x -> x.contains(mara) && x.contains("\"near\":false"));
        System.out.println("TWO PHONES OK");
        System.exit(0);
    }
}
