package com.jkbootup.search.leaf;

import com.jkbootup.search.SearchProperties;
import com.jkbootup.search.core.query.CollectionStats;
import com.jkbootup.search.wire.Wire;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.OncePerRequestFilter;

/** What the root may ask. Never reachable from outside: network policy, and a shared secret for the case that the policy is wrong. */
@RestController
@RequestMapping("/internal")
@ConditionalOnProperty(name = "search.role", havingValue = "leaf")
public class LeafController {
    private final LeafService leaf;
    private final boolean faults;

    public LeafController(LeafService leaf, SearchProperties props) { this.leaf = leaf; this.faults = props.faults(); }

    @PostMapping("/search") Wire.SearchAnswer search(@RequestBody Wire.SearchCall call) { return leaf.search(call); }
    @PostMapping("/stats") CollectionStats stats(@RequestBody Wire.StatsCall call) { return leaf.stats(call.terms()); }
    @PostMapping("/snippets") Wire.SnippetAnswer snippets(@RequestBody Wire.SnippetCall call) { return leaf.snippets(call); }
    @PostMapping("/suggest") Wire.SuggestAnswer suggest(@RequestBody Wire.SuggestCall call) { return leaf.suggest(call.word()); }
    @GetMapping("/status") Wire.Status status() { return leaf.status(); }

    /** Exists only where SEARCH_FAULTS=true, which the Kubernetes files never set. */
    @PostMapping("/fault") ResponseEntity<Void> fault(@RequestBody Wire.Fault fault) {
        if (!faults) return ResponseEntity.notFound().build();
        leaf.fault(fault);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(LeafService.Busy.class) ResponseEntity<Void> busy() { return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build(); }

    @Component
    @ConditionalOnProperty(name = "search.role", havingValue = "leaf")
    static class TokenFilter extends OncePerRequestFilter {
        private final byte[] token;
        private final String shard;

        TokenFilter(SearchProperties props) { this.token = props.internalToken().getBytes(StandardCharsets.UTF_8); this.shard = Integer.toString(props.leaf().shard()); }

        @Override protected boolean shouldNotFilter(HttpServletRequest r) { return r.getRequestURI().startsWith("/actuator"); }

        @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
            String given = request.getHeader(Wire.TOKEN);
            // isEqual takes the same time for every wrong token, so the time tells nothing about it.
            if (given == null || !MessageDigest.isEqual(token, given.getBytes(StandardCharsets.UTF_8))) { response.sendError(HttpServletResponse.SC_UNAUTHORIZED); return; }
            String wanted = request.getHeader(Wire.SHARD);
            if (wanted != null && !wanted.equals(shard)) { response.sendError(HttpStatus.MISDIRECTED_REQUEST.value()); return; }
            chain.doFilter(request, response);
        }
    }

    /** Part of readiness: a leaf that is still reading the log would answer with holes. */
    @Component("leafCaughtUp")
    @ConditionalOnProperty(name = "search.role", havingValue = "leaf")
    static class CaughtUp implements HealthIndicator {
        private final LeafService leaf;

        CaughtUp(LeafService leaf) { this.leaf = leaf; }

        @Override public Health health() {
            Wire.Status s = leaf.status();
            return (leaf.ready() ? Health.up() : Health.outOfService()).withDetail("sequence", s.sequence()).withDetail("lag", s.lag()).build();
        }
    }
}
