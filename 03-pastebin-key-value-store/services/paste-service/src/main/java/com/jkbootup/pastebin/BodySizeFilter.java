package com.jkbootup.pastebin;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Refuses a request whose declared body is far larger than any paste, before the JSON parser reads it into memory. The edge proxy
 * enforces the same limit for chunked bodies that declare no length (see design/SPEC §8).
 */
@Component
class BodySizeFilter extends OncePerRequestFilter {
    static final long MAX_BODY = 1_048_576L;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        if (request.getContentLengthLong() > MAX_BODY) {
            response.setStatus(413);
            response.setContentType("application/problem+json");
            response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"CONTENT_TOO_LARGE\",\"status\":413,\"code\":\"CONTENT_TOO_LARGE\",\"detail\":\"the request body is limited to 1 MiB\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
