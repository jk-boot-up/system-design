package com.jkbootup.crawler.fetch;

import com.jkbootup.crawler.CrawlerProperties;
import com.jkbootup.crawler.core.UrlNormalizer;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Fetches one page. Redirects are followed by hand (at most {@code maxRedirects}) so every hop is normalised and checked by the
 * {@link UrlGuard}; the body is read only up to {@code maxBodyBytes}; only HTML is accepted.
 */
@Component
public class Fetcher {
    public enum Outcome { OK, NOT_HTML, TOO_LARGE, HTTP_ERROR, BLOCKED, TOO_MANY_REDIRECTS, FAILED }

    public record Result(Outcome outcome, String finalUrl, int status, String body, String detail) {
        static Result of(Outcome o, String url, int status, String detail) { return new Result(o, url, status, null, detail); }
    }

    private final HttpClient http;
    private final CrawlerProperties props;
    private final UrlGuard guard;

    public Fetcher(CrawlerProperties props) {
        this.props = props;
        this.guard = new UrlGuard(props.allowPrivateAddresses());
        this.http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(props.connectTimeout()).build();
    }

    public UrlGuard guard() { return guard; }

    public Result fetch(String url) {
        String current = url;
        for (int hop = 0; hop <= props.maxRedirects(); hop++) {
            if (!guard.isAllowed(current)) return Result.of(Outcome.BLOCKED, current, 0, "address not allowed");
            try {
                var req = HttpRequest.newBuilder(URI.create(current)).timeout(props.requestTimeout())
                        .header("User-Agent", props.userAgent()).header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.1").GET().build();
                HttpResponse<InputStream> resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
                int status = resp.statusCode();
                try (InputStream in = resp.body()) {
                    if (status >= 300 && status < 400) {
                        String from = current;
                        Optional<String> next = resp.headers().firstValue("Location").flatMap(l -> UrlNormalizer.normalize(from, l));
                        if (next.isEmpty()) return Result.of(Outcome.HTTP_ERROR, current, status, "redirect without a usable Location");
                        current = next.get();
                        continue;
                    }
                    if (status != 200) return Result.of(Outcome.HTTP_ERROR, current, status, "status " + status);
                    String type = resp.headers().firstValue("Content-Type").orElse("");
                    if (!type.toLowerCase().startsWith("text/html") && !type.toLowerCase().startsWith("application/xhtml")) return Result.of(Outcome.NOT_HTML, current, status, type);
                    byte[] body = in.readNBytes(props.maxBodyBytes() + 1);
                    if (body.length > props.maxBodyBytes()) return Result.of(Outcome.TOO_LARGE, current, status, "more than " + props.maxBodyBytes() + " bytes");
                    return new Result(Outcome.OK, current, status, new String(body, charset(type)), null);
                }
            } catch (IOException | RuntimeException e) {
                return Result.of(Outcome.FAILED, current, 0, e.getClass().getSimpleName() + ": " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Result.of(Outcome.FAILED, current, 0, "interrupted");
            }
        }
        return Result.of(Outcome.TOO_MANY_REDIRECTS, current, 0, "more than " + props.maxRedirects() + " redirects");
    }

    /** The robots.txt body, or the status that came back instead. */
    public Result fetchRobots(String origin) {
        String robots = origin + "/robots.txt";
        if (!guard.isAllowed(robots)) return Result.of(Outcome.BLOCKED, robots, 0, "address not allowed");
        try {
            var req = HttpRequest.newBuilder(URI.create(robots)).timeout(props.requestTimeout()).header("User-Agent", props.userAgent()).GET().build();
            HttpResponse<InputStream> resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = resp.body()) {
                byte[] body = in.readNBytes(512 * 1024);                                   // RFC 9309: parse at least 500 KiB
                return new Result(Outcome.OK, robots, resp.statusCode(), new String(body, StandardCharsets.UTF_8), null);
            }
        } catch (IOException | RuntimeException e) {
            return Result.of(Outcome.FAILED, robots, 0, e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.of(Outcome.FAILED, robots, 0, "interrupted");
        }
    }

    private static Charset charset(String contentType) {
        int i = contentType.toLowerCase().indexOf("charset=");
        if (i < 0) return StandardCharsets.UTF_8;
        try {
            return Charset.forName(contentType.substring(i + 8).replace("\"", "").split(";")[0].strip());
        } catch (RuntimeException e) {
            return StandardCharsets.UTF_8;
        }
    }
}
