package com.jkbootup.auction.api;

import com.jkbootup.auction.live.LiveHub;
import com.jkbootup.auction.service.Problems.Problem;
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

/** RFC 9457 problem details for every error, with a stable "code" that programs can act on. */
@RestControllerAdvice
class ProblemHandler extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ProblemHandler.class);

    @ExceptionHandler
    ResponseEntity<ProblemDetail> problem(Problem p) { return answer(p.status, p.code, p.getMessage(), p.retry); }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> full(LiveHub.FullException e) {
        return answer(HttpStatus.SERVICE_UNAVAILABLE, "TOO_MANY_VIEWERS", "This node serves as many viewers as it can.", true);
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ProblemDetail> database(RuntimeException e) {
        log.warn("database problem: {}", e.toString());
        return answer(HttpStatus.SERVICE_UNAVAILABLE, "TRY_AGAIN", "The service cannot reach its data at the moment.", true);
    }

    private static ResponseEntity<ProblemDetail> answer(HttpStatus status, String code, String detail, boolean retry) {
        var body = ProblemDetail.forStatusAndDetail(status, detail);
        body.setProperty("code", code);
        var response = ResponseEntity.status(status);
        if (retry) response.header("Retry-After", "1");
        return response.body(body);
    }
}
