package com.jkbootup.scheduler.api;

import com.jkbootup.scheduler.SchedulerProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Two kinds of callers with separate tokens: clients define jobs of their own tenant, workers take tasks. A stolen worker token cannot create a job, and a
 * client token cannot claim another tenant's payloads.
 */
@Component
class AccessFilter extends OncePerRequestFilter {
    static final String TENANT = "tenant";
    private static final int MAX_BODY = 256 * 1024;

    private final Map<String, byte[]> clients = new LinkedHashMap<>();
    private final byte[] worker;

    AccessFilter(SchedulerProperties p) {
        if (p.clientTokens() == null || p.clientTokens().isBlank() || p.workerToken() == null || p.workerToken().length() < 16)
            throw new IllegalStateException("set SCHEDULER_CLIENT_TOKENS (tenant:token,...) and SCHEDULER_WORKER_TOKEN (16 characters or more)");
        for (String pair : p.clientTokens().split(",")) {
            String[] t = pair.trim().split(":", 2);
            if (t.length != 2 || !t[0].matches("[a-z0-9-]{1,40}") || t[1].length() < 16) throw new IllegalStateException("bad entry in SCHEDULER_CLIENT_TOKENS");
            clients.put(t[0], hash(t[1]));
        }
        worker = hash(p.workerToken());
    }

    @Override protected boolean shouldNotFilter(HttpServletRequest r) { return !r.getRequestURI().startsWith("/v1/"); }

    @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        if (req.getContentLengthLong() > MAX_BODY) { problem(res, 413, "too-large", "the request body may have 256 KiB"); return; }
        String header = req.getHeader("Authorization");
        byte[] given = hash(header != null && header.startsWith("Bearer ") ? header.substring(7) : "");
        if (req.getRequestURI().startsWith("/v1/tasks/")) {
            if (!MessageDigest.isEqual(given, worker)) { problem(res, 401, "unauthorized", "a worker token is needed"); return; }
        } else {
            String tenant = null;
            for (var c : clients.entrySet()) if (MessageDigest.isEqual(given, c.getValue())) tenant = c.getKey();
            if (tenant == null) { problem(res, 401, "unauthorized", "a client token is needed"); return; }
            req.setAttribute(TENANT, tenant);
        }
        chain.doFilter(req, res);
    }

    private static void problem(HttpServletResponse res, int status, String type, String detail) throws IOException {
        res.setStatus(status);
        res.setContentType("application/problem+json");
        res.getWriter().write("{\"type\":\"urn:problem:scheduler:" + type + "\",\"status\":" + status + ",\"detail\":\"" + detail + "\"}");
    }

    /** Hashes have one length, so the comparison takes the same time whatever was sent. */
    private static byte[] hash(String s) {
        try { return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
