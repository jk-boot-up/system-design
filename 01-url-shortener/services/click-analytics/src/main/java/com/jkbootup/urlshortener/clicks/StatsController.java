package com.jkbootup.urlshortener.clicks;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/links")
class StatsController {
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{3,32}");
    record Daily(LocalDate day, long clicks) {}
    record Stats(String key, long total, int days, List<Daily> daily) {}

    private final ClickRepository repository;
    private final Clock clock;

    StatsController(ClickRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** A link with no recorded clicks answers zeros: this service does not know which links exist (url-service owns that). */
    @GetMapping("/{key}/stats")
    ResponseEntity<?> stats(@PathVariable String key, @RequestParam(defaultValue = "30") int days) {
        if (!KEY.matcher(key).matches()) return problem(404, "LINK_NOT_FOUND", "no such link");
        if (days < 1 || days > 366) return problem(400, "INVALID_DAYS", "days must be between 1 and 366");
        LocalDate from = LocalDate.now(clock.withZone(ZoneOffset.UTC)).minusDays(days - 1L);
        var daily = repository.lastDays(key, from).stream().map(d -> new Daily(d.day(), d.clicks())).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Stats(key, repository.total(key), days, daily));
    }

    private static ResponseEntity<ProblemDetail> problem(int status, String code, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
        p.setTitle(code);
        p.setProperty("code", code);
        return ResponseEntity.status(status).body(p);
    }
}
