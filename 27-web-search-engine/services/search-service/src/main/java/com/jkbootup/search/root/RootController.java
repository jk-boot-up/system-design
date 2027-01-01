package com.jkbootup.search.root;

import com.jkbootup.search.SearchProperties;
import com.jkbootup.search.core.index.PageDoc;
import com.jkbootup.search.core.query.QueryParser;
import com.jkbootup.search.store.PageLog;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** The public interface: search for everybody, page changes for the crawler. */
@RestController
@RequestMapping("/v1")
@ConditionalOnProperty(name = "search.role", havingValue = "root")
public class RootController extends ResponseEntityExceptionHandler {
    /** A crawled page. Sending it again is harmless: the crawl time decides which version counts. */
    public record PageBody(@NotBlank @Size(max = 2000) String url, @NotNull @Size(max = 500) String title, @NotNull @Size(max = 100_000) String body,
                           @Size(max = 1000) List<@NotBlank @Size(max = 2000) String> links, @Positive long crawledAt) { }

    static final class Forbidden extends RuntimeException { }

    private final RootService root;
    private final PageLog pages;
    private final SearchProperties props;

    public RootController(RootService root, PageLog pages, SearchProperties props) { this.root = root; this.pages = pages; this.props = props; }

    @GetMapping("/search")
    SearchResponse search(@RequestParam String q, @RequestParam(defaultValue = "0") int from, @RequestParam(defaultValue = "10") int size, @RequestParam(defaultValue = "all") String mode,
                          @RequestParam(defaultValue = "shard") String stats, @RequestParam(defaultValue = "true") boolean hedge, @RequestParam(defaultValue = "true") boolean cache) {
        if (q.length() > 300) throw new IllegalArgumentException("q may have at most 300 characters");
        if (size < 1 || size > 50) throw new IllegalArgumentException("size must be between 1 and 50");
        if (from < 0 || from + size > RootService.DEEPEST) throw new IllegalArgumentException("from + size must be between 1 and " + RootService.DEEPEST);
        if (!List.of("all", "any").contains(mode)) throw new IllegalArgumentException("mode must be all or any");
        if (!List.of("shard", "global").contains(stats)) throw new IllegalArgumentException("stats must be shard or global");
        // Without the test switch nobody can force the expensive way.
        boolean measure = props.faults();
        return root.search(new SearchRequest(q, from, size, QueryParser.Mode.valueOf(mode.toUpperCase(Locale.ROOT)), stats.equals("global"), hedge || !measure, cache || !measure));
    }

    @PutMapping("/pages")
    ResponseEntity<PageLog.Written> put(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization, @Valid @RequestBody PageBody b) {
        admin(authorization);
        PageDoc page = PageDoc.of(address(b.url()), b.title(), b.body(), b.crawledAt());
        long[] links = b.links() == null ? new long[0] : b.links().stream().mapToLong(PageDoc::pageId).distinct().toArray();
        PageLog.Written w = pages.put(page, links, props.shards());
        return ResponseEntity.status(w.outcome() == PageLog.Outcome.CREATED ? HttpStatus.CREATED : HttpStatus.OK).body(w);
    }

    @DeleteMapping("/pages")
    PageLog.Written delete(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization, @RequestParam String url, @RequestParam long crawledAt) {
        admin(authorization);
        return pages.delete(PageDoc.pageId(address(url)), crawledAt, props.shards());
    }

    @GetMapping("/status")
    List<List<RootService.ReplicaStatus>> status(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        admin(authorization);
        return root.status();
    }

    private void admin(String authorization) {
        byte[] want = ("Bearer " + props.adminToken()).getBytes(StandardCharsets.UTF_8);
        if (authorization == null || !MessageDigest.isEqual(want, authorization.getBytes(StandardCharsets.UTF_8))) throw new Forbidden();
    }

    /** Only http and https: a "javascript:" address in a result list would run in the reader's browser. */
    private static String address(String url) {
        URI u;
        try { u = URI.create(url.strip()); } catch (IllegalArgumentException e) { throw new IllegalArgumentException("url is not a valid address"); }
        if (u.getHost() == null || !("http".equals(u.getScheme()) || "https".equals(u.getScheme()))) throw new IllegalArgumentException("url must start with http:// or https:// and name a host");
        return u.normalize().toString();
    }

    // ---------- errors as RFC 9457 problem details ----------

    @ExceptionHandler(IllegalArgumentException.class) ProblemDetail bad(IllegalArgumentException e) { return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage()); }

    @ExceptionHandler(Forbidden.class) ResponseEntity<ProblemDetail> forbidden() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer").body(ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "an administrator token is needed"));
    }

    @ExceptionHandler({RootService.Overloaded.class, RootService.NothingAnswered.class}) ResponseEntity<ProblemDetail> unavailable(RuntimeException e) { return later(e.getMessage()); }

    @ExceptionHandler({DataAccessException.class, TransactionException.class}) ResponseEntity<ProblemDetail> logAway(Exception e) {
        logger.warn("page log not available: " + e.getMessage());
        return later("page changes cannot be accepted right now; searching still works");
    }

    private static ResponseEntity<ProblemDetail> later(String why) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "1").body(ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, why));
    }
}
