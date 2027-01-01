package com.jkbootup.proximity.friends;

import io.lettuce.core.RedisException;
import java.net.URI;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Every error has the form of RFC 9457, with a stable code for programs and a sentence for people. */
@RestControllerAdvice
class Problems extends ResponseEntityExceptionHandler {
    private static ResponseEntity<ProblemDetail> problem(int status, String code, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
        p.setType(URI.create("urn:problem:" + code));
        p.setProperty("code", code);
        var response = ResponseEntity.status(status);
        if (status == 503) response.header("Retry-After", "2");
        return response.body(p);
    }

    @ExceptionHandler ResponseEntity<ProblemDetail> known(ApiException e) { return problem(e.status, e.code, e.getMessage()); }

    @ExceptionHandler ResponseEntity<ProblemDetail> invalid(IllegalArgumentException e) { return problem(400, "invalid-request", e.getMessage()); }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ProblemDetail> storeAway(RuntimeException e) {
        logger.warn("the database did not answer: " + e.getMessage());
        return problem(503, "store-unavailable", "the store of friends does not answer; try again shortly");
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> busAway(RedisException e) {
        logger.warn("Redis did not answer: " + e);
        return problem(503, "positions-unavailable", "the latest positions cannot be read; try again shortly");
    }

    /** A value that its constructor refuses arrives here, wrapped by the JSON reader: show the sentence of the constructor. */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException e, org.springframework.http.HttpHeaders headers, org.springframework.http.HttpStatusCode status, org.springframework.web.context.request.WebRequest request) {
        for (Throwable t = e; t != null; t = t.getCause())
            if (t instanceof IllegalArgumentException) return handleExceptionInternal(e, problem(400, "invalid-request", t.getMessage()).getBody(), headers, status, request);
        return handleExceptionInternal(e, problem(400, "invalid-request", "the body is not the JSON object this address expects").getBody(), headers, status, request);
    }
}
