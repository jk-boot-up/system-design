package com.jkbootup.objects.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.objects.core.SigV4;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Signed requests over real HTTP, through the real node client, to a small stand-in for the nodes on this computer. */
@Tag("containers")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"objects.maintenance=false", "objects.node-token=test", "management.server.port=0",
        "objects.keys=alice:alice-secret-0123456789:alice,bob:bob-secret-0123456789:bob,root:root-secret-0123456789:root:admin"})
@Timeout(60)
class HttpIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine").withStartupTimeout(java.time.Duration.ofMinutes(4));   // a busy computer needs more than the usual minute
    static final Map<String, byte[]> SHARDS = new ConcurrentHashMap<>();
    static final HttpServer NODES;

    static {
        POSTGRES.start();
        try {
            NODES = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) { throw new ExceptionInInitializerError(e); }
        NODES.createContext("/", x -> {
            try (x) {
                String path = x.getRequestURI().getPath();
                boolean put = x.getRequestMethod().equals("PUT");
                if (put) SHARDS.put(path, x.getRequestBody().readAllBytes());
                byte[] b = put ? new byte[0] : SHARDS.get(path);
                x.sendResponseHeaders(put ? 201 : b == null ? 404 : 200, b == null || b.length == 0 ? -1 : b.length);
                if (b != null && b.length > 0) x.getResponseBody().write(b);
            }
        });
        NODES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        StringBuilder nodes = new StringBuilder();
        for (int i = 1; i <= 7; i++) nodes.append(i > 1 ? "," : "").append(i).append('=').append("aaabbcc".charAt(i - 1)).append("=http://localhost:").append(NODES.getAddress().getPort()).append("/n").append(i);
        r.add("objects.nodes", nodes::toString);
    }

    @LocalServerPort int port;
    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<byte[]> call(String user, String method, String path, byte[] body, String... headers) throws Exception {
        String host = "localhost:" + port, stamp = SigV4.stamp(Instant.now()), raw = path.contains("?") ? path.substring(0, path.indexOf('?')) : path, query = path.contains("?") ? path.substring(path.indexOf('?') + 1) : "";
        var b = HttpRequest.newBuilder(URI.create("http://" + host + path)).timeout(java.time.Duration.ofSeconds(20)).header("x-amz-date", stamp).header("x-amz-content-sha256", SigV4.UNSIGNED)
                .header("Authorization", SigV4.authorization(method, host, raw, query, SigV4.UNSIGNED, stamp, user, user + "-secret-0123456789"));
        if (headers.length > 0) b.headers(headers);
        return http.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    @Test
    void theJourneyOfAnObject() throws Exception {
        assertThat(call("alice", "PUT", "/journey", null).statusCode()).isEqualTo(200);
        byte[] d = new byte[5_000_000];
        new java.util.Random(3).nextBytes(d);
        var put = call("alice", "PUT", "/journey/dir/my%20file.bin", d, "x-amz-meta-colour", "blue", "Content-Type", "application/x-www-form-urlencoded");
        assertThat(put.statusCode()).isEqualTo(200);
        var get = call("alice", "GET", "/journey/dir/my%20file.bin", null);
        assertThat(get.body()).isEqualTo(d);
        assertThat(get.headers().firstValue("x-amz-meta-colour")).contains("blue");
        String etag = get.headers().firstValue("ETag").orElseThrow();
        assertThat(call("alice", "GET", "/journey/dir/my%20file.bin", null, "If-None-Match", etag).statusCode()).isEqualTo(304);
        var part = call("alice", "GET", "/journey/dir/my%20file.bin", null, "Range", "bytes=-5");
        assertThat(part.statusCode()).isEqualTo(206);
        assertThat(part.headers().firstValue("Content-Range")).contains("bytes 4999995-4999999/5000000");
        assertThat(call("alice", "GET", "/journey/dir/my%20file.bin", null, "Range", "bytes=6000000-").statusCode()).isEqualTo(416);
        assertThat(new String(call("alice", "GET", "/journey?delimiter=%2F", null).body())).contains("\"commonPrefixes\":[\"dir/\"]");
        assertThat(new String(call("alice", "GET", "/journey?events", null).body())).contains("ObjectCreated");
        assertThat(call("alice", "DELETE", "/journey", null).statusCode()).isEqualTo(409);
        assertThat(call("alice", "DELETE", "/journey/dir/my%20file.bin", null).statusCode()).isEqualTo(204);
        var gone = call("alice", "GET", "/journey/dir/my%20file.bin", null);
        assertThat(gone.statusCode()).isEqualTo(404);
        assertThat(gone.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(new String(gone.body())).contains("NoSuchKey");
    }

    @Test
    void aStrangerGetsNothingAndALinkOpensOneObject() throws Exception {
        call("alice", "PUT", "/private", null);
        call("alice", "PUT", "/private/letter", "dear".getBytes());
        assertThat(call("bob", "GET", "/private/letter", null).statusCode()).isEqualTo(403);
        assertThat(call("bob", "PUT", "/private", null).statusCode()).isEqualTo(409);
        assertThat(call("alice", "GET", "/_admin/nodes", null).statusCode()).isEqualTo(403);
        assertThat(call("root", "GET", "/_admin/nodes", null).statusCode()).isEqualTo(200);
        assertThat(http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/private/letter")).build(), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
        String answer = new String(call("alice", "POST", "/private/letter?presign&expires=60", null).body());
        String url = answer.replaceAll(".*\"url\":\"([^\"]+)\".*", "$1");
        assertThat(http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString()).body()).isEqualTo("dear");
        assertThat(http.send(HttpRequest.newBuilder(URI.create(url.replace("letter", "other"))).build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
    }

    @Test
    void anUploadInPartsOverHttp() throws Exception {
        call("alice", "PUT", "/parts", null);
        String id = new String(call("alice", "POST", "/parts/film?uploads", null).body()).replaceAll(".*\"uploadId\":\"([^\"]+)\".*", "$1");
        byte[] one = new byte[5 << 20], two = {1, 2, 3};
        String a = call("alice", "PUT", "/parts/film?partNumber=1&uploadId=" + id, one).headers().firstValue("ETag").orElseThrow().replace("\"", "");
        String b = call("alice", "PUT", "/parts/film?partNumber=2&uploadId=" + id, two).headers().firstValue("ETag").orElseThrow().replace("\"", "");
        String body = "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + a + "\"},{\"partNumber\":2,\"etag\":\"" + b + "\"}]}";
        assertThat(call("alice", "POST", "/parts/film?uploadId=" + id, "{".getBytes()).statusCode()).isEqualTo(400);
        assertThat(call("alice", "POST", "/parts/film?uploadId=" + id, body.getBytes()).statusCode()).isEqualTo(200);
        var tail = call("alice", "GET", "/parts/film", null, "Range", "bytes=" + (one.length - 1) + "-");
        assertThat(tail.body()).containsExactly(0, 1, 2, 3);
        assertThat(call("alice", "GET", "/parts/film?uploadId=" + java.util.UUID.randomUUID(), null).statusCode()).isEqualTo(404);
    }
}
