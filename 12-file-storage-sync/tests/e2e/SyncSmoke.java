import com.jkbootup.sync.core.Chunker;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;

/**
 * Reference client and journey against the compose stack (two nodes, object storage). Two devices of one user and a second user:
 * device A uploads a 6 MB file; device B learns of it from the change feed on the OTHER node and downloads it; A inserts bytes at the
 * front and only the changed chunks travel; both devices edit from the same version (one conflicted copy, nothing lost); a rename moves
 * no data; a second user uploading the same bytes adds no stored chunk.
 * Run (from 12-file-storage-sync):  (cd services/sync-service && ./gradlew classes) && java -cp services/sync-service/build/classes/java/main tests/e2e/SyncSmoke.java
 */
public class SyncSmoke {
    static final String N1 = System.getenv().getOrDefault("SYNC1", "http://localhost:20281"), N2 = System.getenv().getOrDefault("SYNC2", "http://localhost:20282");
    static final HttpClient HTTP = HttpClient.newHttpClient();
    static final Chunker CHUNKER = new Chunker(64 * 1024, 256 * 1024, 1024 * 1024);

    record Resp(int status, byte[] body) { String text() { return new String(body); } }

    static Resp call(String node, String token, String method, String path, byte[] body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(node + path)).method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (body != null) b.header("Content-Type", method.equals("PUT") ? "application/octet-stream" : "application/json");
        var r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
        return new Resp(r.statusCode(), r.body());
    }

    static Resp json(String node, String token, String method, String path, String json) throws Exception { return call(node, token, method, path, json == null ? null : json.getBytes()); }

    static String sha(byte[] b) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); }

    static String token(String user) throws Exception {
        var r = json(N1, null, "POST", "/api/v1/dev/token", "{\"userId\":\"" + user + "\"}");
        var m = Pattern.compile("\"token\":\"([^\"]*)\"").matcher(r.text());
        if (!m.find()) throw new IllegalStateException("no token: " + r.text());
        return m.group(1);
    }

    static void check(boolean ok, String what) { if (!ok) { System.err.println("FAIL: " + what); System.exit(1); } }

    record Ref(String hash, int size) {}

    record Pushed(int status, String path, int version, boolean conflict, int chunks, int sent) {}

    /** Chunk, ask which chunks the server lacks, upload only those, commit. */
    static Pushed push(String node, String token, String path, Integer base, String device, byte[] data) throws Exception {
        List<Ref> refs = new ArrayList<>();
        var parts = new java.util.HashMap<String, byte[]>();
        for (var s : CHUNKER.split(data)) {
            byte[] part = Arrays.copyOfRange(data, s.offset(), s.offset() + s.length());
            refs.add(new Ref(sha(part), part.length));
            parts.put(sha(part), part);
        }
        String hashes = String.join(",", new LinkedHashSet<>(refs.stream().map(r -> "\"" + r.hash() + "\"").toList()));
        var miss = json(node, token, "POST", "/api/v1/chunks/missing", "{\"hashes\":[" + hashes + "]}");
        var m = Pattern.compile("[0-9a-f]{64}").matcher(miss.text());
        int sent = 0;
        while (m.find()) {
            var up = call(node, token, "PUT", "/api/v1/chunks/" + m.group(), parts.get(m.group()));
            check(up.status() == 204, "chunk upload: " + up.status() + " " + up.text());
            sent++;
        }
        String chunks = String.join(",", refs.stream().map(r -> "{\"hash\":\"" + r.hash() + "\",\"size\":" + r.size() + "}").toList());
        var c = json(node, token, "POST", "/api/v1/files/commit", "{\"path\":\"" + path + "\",\"baseVersion\":" + base + ",\"deviceId\":\"" + device + "\",\"chunks\":[" + chunks + "]}");
        check(c.status() == 201 || c.status() == 202 || c.status() == 200, "commit: " + c.status() + " " + c.text());
        String t = c.text();
        return new Pushed(c.status(), str(t, "path"), num(t, "version"), t.contains("\"conflict\":true"), refs.size(), sent);
    }

    static String str(String json, String key) { var m = Pattern.compile("\"" + key + "\":\"([^\"]*)\"").matcher(json); return m.find() ? m.group(1) : null; }

    static int num(String json, String key) { var m = Pattern.compile("\"" + key + "\":(-?[0-9]+)").matcher(json); return m.find() ? Integer.parseInt(m.group(1)) : -1; }

    static byte[] pull(String node, String token, String path) throws Exception {
        var meta = json(node, token, "GET", "/api/v1/files/meta?path=" + java.net.URLEncoder.encode(path, "UTF-8"), null);
        check(meta.status() == 200, "meta " + path + ": " + meta.status() + " " + meta.text());
        var out = new ByteArrayOutputStream();
        var m = Pattern.compile("\"hash\":\"([0-9a-f]{64})\"").matcher(meta.text());
        while (m.find()) {
            var ch = call(node, token, "GET", "/api/v1/chunks/" + m.group(1), null);
            check(ch.status() == 200 && sha(ch.body()).equals(m.group(1)), "chunk download verifies against its hash");
            out.writeBytes(ch.body());
        }
        return out.toByteArray();
    }

    static byte[] random(int n, long seed) { byte[] b = new byte[n]; new Random(seed).nextBytes(b); return b; }

    public static void main(String[] args) throws Exception {
        for (String n : new String[] {N1, N2}) {
            boolean up = false;
            for (int i = 0; i < 60 && !up; i++) { try { up = call(n, null, "GET", "/actuator/health/readiness", null).status() == 200; } catch (Exception e) { /* starting */ } if (!up) Thread.sleep(2000); }
            check(up, n + " is not ready");
        }
        String r = Long.toString(System.nanoTime() % 1_000_000_000L);
        String alice = token("alice" + r), bob = token("bob" + r);
        byte[] v1 = random(6_000_000, 1);

        // device A (node 1) uploads
        var p1 = push(N1, alice, "/docs/data.bin", null, "laptop", v1);
        check(p1.version() == 1 && p1.sent() == p1.chunks(), "first upload sends every chunk");
        System.out.println("A uploaded 6 MB in " + p1.chunks() + " chunks (all sent)");

        // device B (node 2) sees it in the change feed and downloads it
        var feed = json(N2, alice, "GET", "/api/v1/changes?cursor=0", null);
        check(feed.text().contains("/docs/data.bin"), "B sees the file in the change feed: " + feed.text());
        long cursor = num(feed.text(), "nextCursor");
        check(Arrays.equals(pull(N2, alice, "/docs/data.bin"), v1), "B downloaded identical bytes");
        System.out.println("B (other node) saw it in the feed and downloaded identical bytes");

        // A inserts 200 bytes at the front: only the chunks around the edit travel
        byte[] v2 = new byte[v1.length + 200];
        System.arraycopy(random(200, 2), 0, v2, 0, 200);
        System.arraycopy(v1, 0, v2, 200, v1.length);
        var p2 = push(N1, alice, "/docs/data.bin", 1, "laptop", v2);
        check(p2.version() == 2 && p2.sent() <= 3, "an insertion at the front must send at most 3 chunks, sent " + p2.sent());
        System.out.println("A inserted 200 bytes at the front: " + p2.sent() + " of " + p2.chunks() + " chunks sent");
        var wait = json(N2, alice, "GET", "/api/v1/changes?cursor=" + cursor + "&wait=5", null);
        check(wait.text().contains("\"version\":2"), "B learns of version 2: " + wait.text());
        check(Arrays.equals(pull(N2, alice, "/docs/data.bin"), v2), "B has version 2");

        // both devices edit version 2
        var a = push(N1, alice, "/docs/data.bin", 2, "laptop", random(300_000, 3));
        var b = push(N2, alice, "/docs/data.bin", 2, "phone", random(300_000, 4));
        check(!a.conflict() && b.conflict() && b.status() == 202, "the second editor must get a conflicted copy");
        check(b.path().contains("conflicted copy from phone"), "conflicted copy name: " + b.path());
        check(Arrays.equals(pull(N1, alice, "/docs/data.bin"), random(300_000, 3)) && Arrays.equals(pull(N1, alice, b.path()), random(300_000, 4)), "both edits are kept");
        System.out.println("two edits of the same version: first wins, the other is kept as '" + b.path() + "'");

        // rename moves no data
        var admin = token("admin");
        long chunksBefore = num(json(N1, admin, "GET", "/api/v1/stats", null).text(), "chunks");
        var mv = json(N2, alice, "POST", "/api/v1/files/move", "{\"from\":\"/docs/data.bin\",\"to\":\"/archive/data.bin\",\"baseVersion\":3,\"deviceId\":\"laptop\"}");
        check(mv.status() == 201, "move: " + mv.status() + " " + mv.text());
        check(num(json(N1, admin, "GET", "/api/v1/stats", null).text(), "chunks") == chunksBefore, "a rename must store no chunk");
        check(json(N1, alice, "GET", "/api/v1/files/meta?path=/docs/data.bin", null).status() == 404, "the old path is gone");
        System.out.println("rename: no data moved");

        // dedup across users: same bytes, no new stored chunk, but the bytes are still sent (proof of possession)
        long stored = num(json(N1, admin, "GET", "/api/v1/stats", null).text(), "chunks");
        var pb = push(N2, bob, "/copy.bin", null, "pc", random(300_000, 3));
        check(pb.sent() == pb.chunks(), "bob must send the bytes to prove he has them");
        check(num(json(N1, admin, "GET", "/api/v1/stats", null).text(), "chunks") == stored, "no new chunk stored for the same bytes");
        check(json(N1, bob, "GET", "/api/v1/files/meta?path=/archive/data.bin", null).status() == 404, "bob cannot see alice's files");
        System.out.println("second user, same bytes: sent, but stored once");
        System.out.println("SMOKE OK");
    }
}
