package com.jkbootup.pastebin;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/pastes")
class PasteController {
    record CreateRequest(String content, String language, Long expiresInSeconds) {}
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    record PasteResponse(String id, String url, String language, Instant createdAt, Instant expiresAt, int sizeBytes, String content, String deleteToken) {}

    private final PasteService service;
    private final PasteProperties props;

    PasteController(PasteService service, PasteProperties props) {
        this.service = service;
        this.props = props;
    }

    @PostMapping
    ResponseEntity<PasteResponse> create(@RequestBody CreateRequest body) {
        var c = service.create(body.content(), body.language(), body.expiresInSeconds());
        return ResponseEntity.status(HttpStatus.CREATED).location(URI.create("/api/v1/pastes/" + c.id())).cacheControl(CacheControl.noStore())
                .body(response(c.id(), c.paste(), false, c.deleteToken()));
    }

    @GetMapping("/{id}")
    PasteResponse get(@PathVariable String id) {
        return response(id, service.get(id), true, null);
    }

    /**
     * The raw text. Served as text/plain so a browser never renders user content as HTML, with nosniff and a sandboxing policy as
     * a second layer. Pastes are public by link, so this is cacheable for a short time.
     */
    @GetMapping(value = "/{id}/raw", produces = "text/plain;charset=UTF-8")
    ResponseEntity<String> raw(@PathVariable String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(java.time.Duration.ofSeconds(30)).cachePublic())
                .header("X-Content-Type-Options", "nosniff").header("Content-Security-Policy", "sandbox").body(service.get(id).content());
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable String id, @RequestHeader(value = "Authorization", required = false) String authorization) {
        String token = authorization != null && authorization.startsWith("Bearer ") ? authorization.substring(7).strip() : null;
        service.delete(id, token);
        return ResponseEntity.noContent().build();
    }

    private PasteResponse response(String id, Paste p, boolean withContent, String token) {
        return new PasteResponse(id, props.baseUrl() + "/" + id, p.language(), p.createdAt(), p.expiresAt(), p.sizeBytes(), withContent ? p.content() : null, token);
    }

    @ExceptionHandler(PasteService.ApiException.class)
    ResponseEntity<ProblemDetail> api(PasteService.ApiException e) {
        var b = ResponseEntity.status(e.status());
        if (e.status() == 401) b.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        if (e.status() == 503) b.header(HttpHeaders.RETRY_AFTER, "2");
        return b.contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem(e.status(), e.code(), e.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, NullPointerException.class})
    ResponseEntity<ProblemDetail> unreadable(Exception e) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem(400, "INVALID_REQUEST", "the request body is missing or not valid JSON for this endpoint"));
    }

    private static ProblemDetail problem(int status, String code, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
        p.setTitle(code);
        p.setProperty("code", code);
        return p;
    }
}
