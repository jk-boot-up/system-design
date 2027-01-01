package com.jkbootup.scheduler.api;

import com.jkbootup.scheduler.store.JobStore;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class Errors extends ResponseEntityExceptionHandler {
    @ExceptionHandler(JobStore.TooManyJobs.class)
    ProblemDetail tooMany() { return ApiProblem.of(HttpStatus.CONFLICT, "job-limit", "this tenant has reached its number of jobs"); }

    /** The database is away. Every write of this API may be repeated, so "try again" is honest advice. */
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ProblemDetail> store(Exception e) {
        logger.warn("database error", e);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "2")
                .body(ApiProblem.of(HttpStatus.SERVICE_UNAVAILABLE, "store-unavailable", "the store does not answer; repeat the request"));
    }
}
