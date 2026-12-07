package com.jkbootup.crawler.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Crawls a small synthetic website served from this JVM and checks what was and was not fetched, and how politely. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "crawler.allow-private-addresses=true", "crawler.politeness-delay=150ms", "crawler.workers=4", "crawler.max-body-bytes=20000"})
class CrawlEndToEndTest {
    static HttpServer site;
    static final List<Long> pageTimes = new CopyOnWriteArrayList<>();

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    final HttpClient http = HttpClient.newHttpClient();

    static String origin() { return "http://localhost:" + site.getAddress().getPort(); }

    static void page(String path, String html) {
        site.createContext(path, ex -> {
            pageTimes.add(System.nanoTime());
            byte[] b = html.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
    }

    static void raw(String path, int status, String type, byte[] body, Map<String, String> headers) {
        site.createContext(path, ex -> {
            headers.forEach((k, v) -> ex.getResponseHeaders().add(k, v));
            if (type != null) ex.getResponseHeaders().add("Content-Type", type);
            ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            if (body.length > 0) ex.getResponseBody().write(body);
            ex.close();
        });
    }

    @BeforeAll
    static void startSite() throws IOException {
        site = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        raw("/robots.txt", 200, "text/plain", "User-agent: *\nDisallow: /private/\n".getBytes(), Map.of());
        page("/", "<title>Home</title><a href='/a'>a</a><a href='/b?utm_source=x'>b</a><a href='/private/secret'>s</a><a href='/doc.pdf'>pdf</a>"
                + "<a href='/redir'>r</a><a href='http://other.example.invalid/x'>external</a><a href='mailto:x@y.z'>m</a><a rel='nofollow' href='/nofollow'>n</a>");
        page("/a", "<title>A</title><a href='/'>home</a><a href='/b'>b</a><a href='/deep1'>d</a>");
        page("/b", "<title>B</title><a href='/a'>a</a>");
        page("/deep1", "<title>D1</title><a href='/deep2'>next</a>");
        page("/deep2", "<title>D2</title><a href='/deep3'>next</a>");
        page("/deep3", "<title>D3</title>");
        page("/private/secret", "<title>SECRET</title>");
        page("/nofollow", "<title>NOFOLLOW</title>");
        page("/same1", "<title>Same</title><p>identical</p>");
        page("/same2", "<title>Same</title><p>identical</p>");
        page("/dups", "<title>d</title><a href='/same1'>1</a><a href='/same2'>2</a>");
        raw("/doc.pdf", 200, "application/pdf", new byte[] {1, 2, 3}, Map.of());
        raw("/redir", 302, null, new byte[0], Map.of("Location", "/b"));
        site.start();
    }

    @AfterAll
    static void stopSite() { site.stop(0); }

    private JsonNode post(String body) throws Exception {
        var r = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/crawls")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        return json.readTree(r.body());
    }

    private int postStatus(String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/crawls")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private JsonNode get(String path) throws Exception {
        return json.readTree(http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(), HttpResponse.BodyHandlers.ofString()).body());
    }

    private JsonNode await(String id) throws Exception {
        for (int i = 0; i < 200; i++) {
            JsonNode s = get("/api/v1/crawls/" + id);
            if (!s.get("state").asString().equals("RUNNING")) return s;
            Thread.sleep(100);
        }
        throw new AssertionError("crawl did not finish");
    }

    private List<String> urls(String id) throws Exception {
        return get("/api/v1/crawls/" + id + "/pages").get("pages").valueStream().map(p -> p.get("url").asString().replace(origin(), "")).toList();
    }

    @Test
    void crawlsTheSiteRespectingRobotsAndDepth() throws Exception {
        JsonNode started = post("{\"seeds\":[\"" + origin() + "/\"],\"maxDepth\":2,\"maxPages\":50}");
        JsonNode done = await(started.get("id").asString());
        assertThat(done.get("state").asString()).isEqualTo("COMPLETED");
        List<String> urls = urls(started.get("id").asString());
        assertThat(urls).contains("/", "/a", "/b", "/deep1")
                .doesNotContain("/private/secret", "/nofollow", "/deep2", "/deep3", "/doc.pdf");       // robots, nofollow, depth 2 stops before deep2
        assertThat(urls).doesNotHaveDuplicates();                                                     // /b and /b?utm_source=x are one URL; /redir lands on /b
        assertThat(done.get("skipped").get("robots").asInt()).isEqualTo(1);
        assertThat(done.get("skipped").get("not_html").asInt()).isEqualTo(1);
    }

    @Test
    void nothingBeyondTheDepthLimitIsFetched() throws Exception {
        JsonNode started = post("{\"seeds\":[\"" + origin() + "/\"],\"maxDepth\":1}");
        JsonNode done = await(started.get("id").asString());
        List<String> urls = urls(started.get("id").asString());
        assertThat(urls).contains("/", "/a", "/b").doesNotContain("/deep1");
        assertThat(done.get("pagesFetched").asInt()).isEqualTo(urls.size());
    }

    @Test
    void theHostIsNeverHitFasterThanThePolitenessDelay() throws Exception {
        pageTimes.clear();
        JsonNode started = post("{\"seeds\":[\"" + origin() + "/\"],\"maxDepth\":2,\"maxPages\":6}");
        await(started.get("id").asString());
        var times = List.copyOf(pageTimes).stream().sorted().toList();
        assertThat(times.size()).isGreaterThanOrEqualTo(4);
        for (int i = 1; i < times.size(); i++) {
            assertThat(Duration.ofNanos(times.get(i) - times.get(i - 1))).as("gap %d", i).isGreaterThanOrEqualTo(Duration.ofMillis(140));   // 150 ms minus timer slack
        }
    }

    @Test
    void identicalContentUnderTwoUrlsIsCountedAsADuplicate() throws Exception {
        JsonNode started = post("{\"seeds\":[\"" + origin() + "/dups\"],\"maxDepth\":1}");
        JsonNode done = await(started.get("id").asString());
        assertThat(done.get("pagesFetched").asInt()).isEqualTo(3);
        assertThat(done.get("duplicatePages").asInt()).isEqualTo(1);
    }

    @Test
    void refusesBadInput() throws Exception {
        assertThat(post("{\"seeds\":[]}").get("code").asString()).isEqualTo("INVALID_SEEDS");
        assertThat(post("{\"seeds\":[\"ftp://x/y\"]}").get("code").asString()).isEqualTo("INVALID_SEEDS");
        assertThat(post("{\"seeds\":[\"http://a.example/\"],\"maxPages\":0}").get("code").asString()).isEqualTo("INVALID_MAX_PAGES");
        assertThat(post("{\"seeds\":[\"http://a.example/\"],\"maxDepth\":99}").get("code").asString()).isEqualTo("INVALID_MAX_DEPTH");
        assertThat(postStatus("not json")).isEqualTo(400);
        assertThat(get("/api/v1/crawls/nope").get("code").asString()).isEqualTo("CRAWL_NOT_FOUND");
    }
}
