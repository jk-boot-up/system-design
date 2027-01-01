package com.jkbootup.hotel.api;

import com.jkbootup.hotel.ApiException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Every error is a problem document (RFC 9457) with a stable {@code code}. Details of unexpected errors stay in the log. */
@RestControllerAdvice
class Problems extends ResponseEntityExceptionHandler {
    private static ResponseEntity<Object> problem(int status, String code, String detail, java.util.Map<String, Object> extra) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
        p.setTitle(code);
        p.setProperty("code", code);
        extra.forEach(p::setProperty);
        var b = ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON);
        return (status == 503 ? b.header("Retry-After", "1") : b).body(p);
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Object> api(ApiException e) { return problem(e.status, e.code, e.getMessage(), e.extra); }

    /** No connection to PostgreSQL, or none free in time: the caller may safely repeat the request with the same key. */
    @ExceptionHandler({CannotCreateTransactionException.class, DataAccessResourceFailureException.class})
    ResponseEntity<Object> database(Exception e) {
        logger.warn("database not available: " + e.getMessage());
        return problem(503, "UNAVAILABLE", "please send the same request again", java.util.Map.of());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception e) {
        logger.error("unexpected error", e);
        return problem(500, "INTERNAL", "unexpected error", java.util.Map.of());
    }

    /** What Spring itself refuses: a missing parameter, a date that is not one, an unknown field. */
    @Override protected ResponseEntity<Object> handleExceptionInternal(Exception e, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return problem(status.value(), status.value() == 404 ? "NOT_FOUND" : status.is4xxClientError() ? "INVALID_REQUEST" : "INTERNAL", status.is4xxClientError() ? "the request could not be read: check names, types and dates" : "unexpected error", java.util.Map.of());
    }
}
