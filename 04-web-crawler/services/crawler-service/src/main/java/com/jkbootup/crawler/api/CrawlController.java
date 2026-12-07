package com.jkbootup.crawler.api;

import com.jkbootup.crawler.CrawlEngine;
import com.jkbootup.crawler.CrawlEngine.ApiException;
import com.jkbootup.crawler.CrawlEngine.Crawl;
import com.jkbootup.crawler.CrawlEngine.PageRecord;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/crawls")
class CrawlController {
    record StartRequest(List<String> seeds, Integer maxPages, Integer maxDepth, Boolean sameHostOnly) {}
    record CrawlView(String id, String state, Instant startedAt, List<String> seeds, int maxPages, int maxDepth, boolean sameHostOnly,
                     int pagesFetched, int queued, Map<String, Integer> skipped, int duplicatePages) {}
    record PagesView(String crawlId, int total, List<PageRecord> pages) {}

    private final CrawlEngine engine;

    CrawlController(CrawlEngine engine) { this.engine = engine; }

    @PostMapping
    ResponseEntity<CrawlView> start(@RequestBody StartRequest r) {
        Crawl c = engine.start(r.seeds(), r.maxPages(), r.maxDepth(), r.sameHostOnly());
        return ResponseEntity.status(HttpStatus.ACCEPTED).location(URI.create("/api/v1/crawls/" + c.id)).body(view(c));
    }

    @GetMapping("/{id}")
    CrawlView status(@PathVariable String id) { return view(engine.get(id)); }

    @GetMapping("/{id}/pages")
    PagesView pages(@PathVariable String id, @RequestParam(defaultValue = "100") int limit, @RequestParam(defaultValue = "0") int offset) {
        Crawl c = engine.get(id);
        List<PageRecord> snapshot;
        synchronized (c.pages) { snapshot = List.copyOf(c.pages); }
        int from = Math.min(Math.max(0, offset), snapshot.size()), to = Math.min(snapshot.size(), from + Math.max(1, Math.min(limit, 1000)));
        return new PagesView(c.id, snapshot.size(), snapshot.subList(from, to));
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> stop(@PathVariable String id) {
        engine.stop(id);
        return ResponseEntity.accepted().build();
    }

    private static CrawlView view(Crawl c) {
        List<PageRecord> snapshot;
        synchronized (c.pages) { snapshot = List.copyOf(c.pages); }
        return new CrawlView(c.id, c.state.name(), c.startedAt, c.seeds, c.maxPages, c.maxDepth, c.sameHostOnly, snapshot.size(), c.queued(),
                c.skipped.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().get())),
                (int) snapshot.stream().filter(p -> p.duplicateOf() != null).count());
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> api(ApiException e) { return problem(e.status, e.code, e.getMessage()); }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> unreadable(Exception e) { return problem(400, "INVALID_REQUEST", "the request body is missing or not valid JSON for this endpoint"); }

    private static ResponseEntity<ProblemDetail> problem(int status, String code, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
        p.setTitle(code);
        p.setProperty("code", code);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(p);
    }
}
