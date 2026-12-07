package com.jkbootup.ratelimiter.api;

import com.jkbootup.ratelimiter.algo.Decision;
import com.jkbootup.ratelimiter.algo.Rule;
import com.jkbootup.ratelimiter.decision.Outcome;
import com.jkbootup.ratelimiter.decision.ResilientLimiter;
import com.jkbootup.ratelimiter.rules.RuleRegistry;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class DecisionController {
    /** Printable ASCII, no braces (braces are Redis hash-tag syntax). Callers hash identifiers that are PII or non-ASCII. */
    private static final Pattern KEY = Pattern.compile("[\\x21-\\x7A\\x7C\\x7E]{1,256}");

    private final RuleRegistry rules;
    private final ResilientLimiter limiter;

    DecisionController(RuleRegistry rules, ResilientLimiter limiter) {
        this.rules = rules;
        this.limiter = limiter;
    }

    @PostMapping("/decisions")
    ResponseEntity<?> decide(@RequestBody DecisionRequest request) {
        if (request == null || request.rule() == null || request.key() == null) throw new ApiException(400, "INVALID_REQUEST", "rule and key are required");
        var configured = rules.find(request.rule()).orElseThrow(() -> new ApiException(400, "UNKNOWN_RULE", "no such rule"));
        if (!KEY.matcher(request.key()).matches()) throw new ApiException(400, "INVALID_KEY", "key must be 1-256 printable ASCII characters without { }");
        long cost = request.cost() == null ? 1 : request.cost();
        Rule rule = configured.rule();
        if (cost < 1 || cost > rule.maxCost()) throw new ApiException(400, "INVALID_COST", "cost must be between 1 and " + rule.maxCost());

        Outcome outcome = limiter.decide(configured, request.key(), cost);
        Decision d = outcome.decision();
        var response = new DecisionResponse(d.allowed(), d.limit(), d.remaining(), d.retryAfter().toMillis(), d.resetAfter().toMillis(), outcome.degraded());
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(d.allowed() ? HttpStatus.OK : HttpStatus.TOO_MANY_REQUESTS)
                .cacheControl(CacheControl.noStore());
        headers(builder, rule, d);
        if (d.allowed()) return builder.body(response);

        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, "rate limit exceeded; retry after " + seconds(d.retryAfter().toMillis()) + " s");
        p.setTitle("RATE_LIMITED");
        p.setProperty("code", "RATE_LIMITED");
        p.setProperty("retryAfterMs", response.retryAfterMs());
        p.setProperty("limit", response.limit());
        p.setProperty("remaining", response.remaining());
        p.setProperty("degraded", response.degraded());
        return builder.contentType(MediaType.APPLICATION_PROBLEM_JSON).body(p);
    }

    /**
     * Both header families are sent. The IETF HTTPAPI draft's structured fields ({@code RateLimit-Policy}, {@code RateLimit}) are the
     * direction of travel; {@code RateLimit-Limit/-Remaining/-Reset} are what most clients and gateways read today.
     */
    private static void headers(ResponseEntity.BodyBuilder b, Rule rule, Decision d) {
        long reset = seconds(d.resetAfter().toMillis());
        b.header("RateLimit-Limit", Long.toString(d.limit()));
        b.header("RateLimit-Remaining", Long.toString(d.remaining()));
        b.header("RateLimit-Reset", Long.toString(reset));
        b.header("RateLimit-Policy", "\"" + rule.id() + "\";q=" + rule.limit() + ";w=" + Math.max(1, rule.period().toSeconds()));
        b.header("RateLimit", "\"" + rule.id() + "\";r=" + d.remaining() + ";t=" + reset);
        if (!d.allowed()) b.header(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, seconds(d.retryAfter().toMillis()))));
    }

    private static long seconds(long millis) {
        return (millis + 999) / 1000;
    }
}
