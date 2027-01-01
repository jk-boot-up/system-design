package com.jkbootup.leaderboard.api;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * At most so many requests at once; the next one is refused immediately.
 *
 * <p>With virtual threads there is no thread pool that would limit this by accident. Under too much load every request would be let in, wait for a database
 * connection, and give up seconds later, after its client has gone: all work, no answers. A quick 503 costs nothing, and those who are let in are served.
 */
@Component
class AdmissionFilter extends OncePerRequestFilter {
    private static final String BUSY = "{\"type\":\"urn:leaderboard:busy\",\"title\":\"Service Unavailable\",\"status\":503,"
            + "\"detail\":\"Too many requests at once; send the same request again\",\"code\":\"busy\"}";
    private final Semaphore places;
    private final Counter refused;

    AdmissionFilter(@Value("${leaderboard.max-in-flight}") int maxInFlight, MeterRegistry metrics) {
        places = new Semaphore(maxInFlight);
        refused = metrics.counter("leaderboard_refused_busy");
    }

    /** Health checks and metrics must get through just when it is busy. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) { return !request.getRequestURI().startsWith("/api/"); }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        if (!places.tryAcquire()) {
            refused.increment();
            response.setStatus(503);
            response.setHeader("Retry-After", "1");
            response.setContentType("application/problem+json");
            response.getWriter().write(BUSY);
            return;
        }
        try {
            chain.doFilter(request, response);
        } finally {
            places.release();
        }
    }
}
