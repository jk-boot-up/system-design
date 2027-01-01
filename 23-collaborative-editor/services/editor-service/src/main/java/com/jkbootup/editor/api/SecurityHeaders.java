package com.jkbootup.editor.api;

import com.jkbootup.editor.EditorProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** The page may load and connect to nothing but our own servers, so text from others can never turn into code that calls elsewhere. */
@Component
class SecurityHeaders extends OncePerRequestFilter {
    private final String policy;

    SecurityHeaders(EditorProperties p) {
        StringBuilder connect = new StringBuilder("'self'");
        for (String url : p.publicUrls()) connect.append(' ').append(url).append(' ').append(url.replaceFirst("^http", "ws"));
        policy = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src " + connect + "; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        response.setHeader("Content-Security-Policy", policy);
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Referrer-Policy", "no-referrer");
        chain.doFilter(request, response);
    }
}
