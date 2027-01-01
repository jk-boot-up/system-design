package com.jkbootup.leaderboard.api;

import com.jkbootup.leaderboard.service.ApiException;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Every refusal is an RFC 9457 problem document with a {@code code} that never changes. */
@RestControllerAdvice
class Problems extends ResponseEntityExceptionHandler {
    private static final Logger LOG = LoggerFactory.getLogger(Problems.class);

    @ExceptionHandler
    ResponseEntity<ProblemDetail> refused(ApiException e) { return problem(e.status, e.code, e.getMessage()); }

    /** The score was not accepted, and the client may hand in the same run again: the run id makes that safe. */
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ProblemDetail> databaseDown(RuntimeException e) {
        LOG.warn("database: {}", e.getMessage());
        return problem(503, "try-again", "The score store does not answer; send the same request again");
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> unexpected(RuntimeException e) {
        LOG.error("unexpected", e);
        return problem(500, "internal", "Something went wrong on our side");
    }

    private static ResponseEntity<ProblemDetail> problem(int status, String code, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
        p.setType(URI.create("urn:leaderboard:" + code));
        p.setProperty("code", code);
        ResponseEntity.BodyBuilder b = ResponseEntity.status(status);
        if (status == 503) b.header("Retry-After", "2");
        return b.body(p);
    }
}
