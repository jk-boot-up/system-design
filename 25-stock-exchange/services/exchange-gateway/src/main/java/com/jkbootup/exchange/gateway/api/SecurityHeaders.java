package com.jkbootup.exchange.gateway.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** The page loads only its own files, runs no inline script and cannot be framed; answers with private data are not kept by caches. */
@Component
class SecurityHeaders extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest q, HttpServletResponse r, FilterChain chain) throws ServletException, IOException {
        r.setHeader("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'");
        r.setHeader("X-Content-Type-Options", "nosniff");
        r.setHeader("Referrer-Policy", "no-referrer");
        if (q.getHeader("Authorization") != null) r.setHeader("Cache-Control", "no-store");
        chain.doFilter(q, r);
    }
}
