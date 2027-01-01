package com.jkbootup.exchange.gateway.api;

import com.jkbootup.exchange.gateway.wire.EngineGateway;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Every error as RFC 9457 problem details. */
@RestControllerAdvice
public class Problems extends ResponseEntityExceptionHandler {
    @ExceptionHandler
    ResponseEntity<ProblemDetail> refused(ApiException e) {
        return problem(e.status, e.code, e.getMessage(), false);
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> unknown(EngineGateway.UnknownOutcomeException e) {
        return problem(503, "OUTCOME_UNKNOWN", "No answer in time. The order may have been taken. Send it again with the same clientOrderId: it cannot be taken twice.", true);
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> twice(EngineGateway.InFlightException e) {
        return problem(409, "IN_FLIGHT", "The same request is still under way.", false);
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<ProblemDetail> noDatabase(Exception e) {
        logger.warn("history is not available", e);
        return problem(503, "HISTORY_UNAVAILABLE", "Past orders and trades cannot be read now. Trading goes on.", true);
    }

    private static ResponseEntity<ProblemDetail> problem(int status, String code, String detail, boolean again) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
        p.setProperty("code", code);
        HttpHeaders h = new HttpHeaders();
        if (again) h.set(HttpHeaders.RETRY_AFTER, "1");
        return new ResponseEntity<>(p, h, HttpStatus.valueOf(status));
    }
}
