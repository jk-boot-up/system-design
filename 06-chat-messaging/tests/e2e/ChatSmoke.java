import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * End-to-end journey on the compose stack (run: java tests/e2e/ChatSmoke.java): Alice connects to node 1 and Bob to node 2,
 * they exchange messages in real time, a retried send is not duplicated, an offline user catches up, and presence is visible across nodes.
 */
public class ChatSmoke {
    static final HttpClient HTTP = HttpClient.newHttpClient();
    static final String N1 = "http://localhost:19681", N2 = "http://localhost:19682";

    static String call(String method, String url, String token, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        return HTTP.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\":\"([^\"]*)\"").matcher(json);
        return m.find() ? m.group(1) : "";
    }

    static class Client implements WebSocket.Listener {
        final List<String> frames = new CopyOnWriteArrayList<>();
        final StringBuilder part = new StringBuilder();
        WebSocket ws;

        Client(String node, String token) throws Exception {
            ws = HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI.create(node.replace("http", "ws") + "/ws?token=" + token), this).get();
        }

        public CompletionStage<?> onText(WebSocket w, CharSequence d, boolean last) {
            part.append(d);
            if (last) { frames.add(part.toString()); part.setLength(0); }
            w.request(1);
            return null;
        }

        void send(String s) { ws.sendText(s, true).join(); }

        String await(String contains) throws Exception {
            for (int i = 0; i < 100; i++) {
                for (String f : frames) if (f.contains(contains)) return f;
                Thread.sleep(50);
            }
            throw new AssertionError("no frame containing " + contains + " in " + frames);
        }
    }

    static void check(boolean ok, String what) {
        if (!ok) { System.err.println("FAIL: " + what); System.exit(1); }
        System.out.println("ok: " + what);
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 60; i++) {
            try { if (call("GET", N1 + "/actuator/health/readiness", null, null).contains("UP") && call("GET", N2 + "/actuator/health/readiness", null, null).contains("UP")) break; } catch (Exception ignored) { }
            Thread.sleep(2000);
        }
        String id = Long.toString(System.nanoTime() % 100000000);
        String alice = "alice" + id, bob = "bob" + id, carol = "carol" + id;
        String ta = field(call("POST", N1 + "/api/v1/dev/token", null, "{\"userId\":\"" + alice + "\"}"), "token");
        String tb = field(call("POST", N2 + "/api/v1/dev/token", null, "{\"userId\":\"" + bob + "\"}"), "token");
        String tc = field(call("POST", N2 + "/api/v1/dev/token", null, "{\"userId\":\"" + carol + "\"}"), "token");
        String conv = field(call("POST", N1 + "/api/v1/conversations", ta, "{\"kind\":\"GROUP\",\"title\":\"smoke\",\"members\":[\"" + bob + "\",\"" + carol + "\"]}"), "id");
        check(!conv.isEmpty(), "group conversation created");

        var a = new Client(N1, ta);
        var b = new Client(N2, tb);                                              // a different node from Alice's
        a.send("{\"type\":\"send\",\"conversationId\":\"" + conv + "\",\"clientMsgId\":\"s1\",\"body\":\"hello from node 1\"}");
        check(a.await("\"type\":\"ack\"").contains("\"seq\":1"), "alice's message acknowledged with seq 1");
        check(b.await("hello from node 1").contains("\"senderId\":\"" + alice + "\""), "bob (on node 2) received it in real time");

        a.send("{\"type\":\"send\",\"conversationId\":\"" + conv + "\",\"clientMsgId\":\"s1\",\"body\":\"hello from node 1\"}");
        a.await("\"duplicate\":true");
        Thread.sleep(300);
        check(b.frames.stream().filter(f -> f.contains("\"type\":\"message\"")).count() == 1, "a retried send was delivered once");

        b.send("{\"type\":\"send\",\"conversationId\":\"" + conv + "\",\"clientMsgId\":\"s2\",\"body\":\"hi alice\"}");
        check(a.await("hi alice").contains("\"seq\":2"), "reply arrives in order (seq 2) on the other node");

        String missed = call("GET", N2 + "/api/v1/conversations/" + conv + "/messages?afterSeq=0", tc, null);
        check(missed.contains("hello from node 1") && missed.contains("hi alice"), "carol, who was offline, catches up through the sync API");
        check(call("GET", N1 + "/api/v1/conversations", tc, null).contains("\"unread\":2"), "carol sees 2 unread");
        check(call("GET", N1 + "/api/v1/presence?userIds=" + bob + "," + carol, ta, null).matches(".*\"" + bob + "\":true.*\"" + carol + "\":false.*"), "presence: bob online (seen from node 1), carol offline");
        System.out.println("SMOKE OK");
        System.exit(0);
    }
}
