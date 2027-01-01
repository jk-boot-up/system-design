package com.jkbootup.objects.node;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** The node over real HTTP on a free port. */
@Timeout(60)
class StorageNodeTest {
    @TempDir Path dir;
    private StorageNode node;
    private final HttpClient http = HttpClient.newHttpClient();
    private final String shard = "/shards/" + new UUID(7, 7) + "/0/3";

    @BeforeEach void start() throws IOException { node = new StorageNode("n1", 0, "secret", new VolumeStore(dir, 1 << 20, 1 << 24), 1 << 30, 0.5); node.start(3600, 3600); }

    @AfterEach void stop() throws IOException { node.stop(); }

    private HttpResponse<byte[]> call(String method, String path, byte[] body, String... headers) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + node.port() + path)).header("X-Node-Token", "secret");
        if (headers.length > 0) b.headers(headers);
        return http.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String crc(byte[] b) { return Integer.toHexString(RecordHeader.crc(b, 0, b.length)); }

    @Test
    void storesReadsAndDeletes() throws Exception {
        byte[] d = {5, 6, 7};
        assertThat(call("PUT", shard, d, "X-Crc32c", crc(d)).statusCode()).isEqualTo(201);
        assertThat(call("PUT", shard, d, "X-Crc32c", crc(d)).statusCode()).isEqualTo(200);
        assertThat(call("GET", shard, null).body()).isEqualTo(d);
        assertThat(call("HEAD", shard, null).headers().firstValue("X-Volume")).contains("volume-000001.dat");
        assertThat(new String(call("GET", "/shards", null).body())).isEqualTo(shard.substring(8) + "\n");
        assertThat(call("DELETE", shard, null).statusCode()).isEqualTo(200);
        assertThat(call("GET", shard, null).statusCode()).isEqualTo(404);
    }

    @Test
    void refusesWithoutTokenAndWithWrongChecksum() throws Exception {
        var plain = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + node.port() + shard)).build(), HttpResponse.BodyHandlers.discarding());
        assertThat(plain.statusCode()).isEqualTo(401);
        assertThat(call("PUT", shard, new byte[] {1}, "X-Crc32c", "0").statusCode()).isEqualTo(400);
        assertThat(call("GET", "/shards/nonsense", null).statusCode()).isEqualTo(400);
    }

    /** After a restart a node can get the address that another one had a moment ago. */
    @Test
    void refusesACallThatIsMeantForAnotherNode() throws Exception {
        assertThat(call("GET", "/health", null, "X-Node-Name", "n1").statusCode()).isEqualTo(200);
        assertThat(call("GET", "/health", null, "X-Node-Name", "n2").statusCode()).isEqualTo(421);
        assertThat(call("PUT", shard, new byte[] {1}, "X-Node-Name", "n2", "X-Crc32c", crc(new byte[] {1})).statusCode()).isEqualTo(421);
        assertThat(call("GET", shard, null).statusCode()).isEqualTo(404);
    }

    @Test
    void checkNamesTheMissingShards() throws Exception {
        byte[] d = {1};
        call("PUT", shard, d, "X-Crc32c", crc(d));
        String missing = new UUID(8, 8) + "/2/1";
        var answer = call("POST", "/check", (shard.substring(8) + "\n" + missing + "\n").getBytes());
        assertThat(new String(answer.body())).isEqualTo(missing + "\n");
    }

    @Test
    void metricsAndHealthAreOpenForTheMonitoring() throws Exception {
        assertThat(new String(call("GET", "/metrics", null).body())).contains("node_shards 0", "node_request_seconds_count{op=\"put\"}");
        assertThat(new String(call("GET", "/health", null).body())).contains("\"node\":\"n1\"");
    }
}
