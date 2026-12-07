package com.jkbootup.urlshortener.url.api;

import com.jkbootup.urlshortener.url.link.ApiException;
import com.jkbootup.urlshortener.url.link.InvalidUrlException;
import com.jkbootup.urlshortener.url.link.TargetRefusedException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Every error is an RFC 9457 problem document ({@code application/problem+json}) with a stable {@code code} property. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> api(ApiException e) {
        var builder = ResponseEntity.status(e.status());
        if (e.status() == 401) builder.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return builder.body(problem(e.status(), e.code(), e.getMessage()));
    }

    @ExceptionHandler(InvalidUrlException.class)
    ResponseEntity<ProblemDetail> invalidUrl(InvalidUrlException e) {
        return ResponseEntity.status(400).body(problem(400, "INVALID_URL", e.getMessage()));
    }

    @ExceptionHandler(TargetRefusedException.class)
    ResponseEntity<ProblemDetail> refused(TargetRefusedException e) {
        return ResponseEntity.status(422).body(problem(422, "TARGET_REFUSED", e.getMessage()));
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex, HttpHeaders headers,
                                                                  HttpStatusCode status, WebRequest request) {
        return ResponseEntity.badRequest().contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem(400, "INVALID_REQUEST", "the request body is missing or not valid JSON for this endpoint"));
    }

    private static ProblemDetail problem(int status, String code, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
        p.setTitle(code);
        p.setProperty("code", code);
        return p;
    }
}
