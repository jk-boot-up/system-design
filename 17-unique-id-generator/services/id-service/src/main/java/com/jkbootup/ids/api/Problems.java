package com.jkbootup.ids.api;

import com.jkbootup.ids.core.IdRefusedException;
import com.jkbootup.ids.core.SegmentAllocator.UnknownTagException;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.util.Locale;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class Problems {
    private final MeterRegistry meters;

    Problems(MeterRegistry meters) {
        this.meters = meters;
    }

    /** 503 with Retry-After: another node can very likely answer now, and this one can later. */
    @ExceptionHandler
    ResponseEntity<ProblemDetail> refused(IdRefusedException e) {
        String reason = e.reason().name().toLowerCase(Locale.ROOT).replace('_', '-');
        meters.counter("ids.refused", "reason", reason).increment();
        ProblemDetail d = problem(HttpStatus.SERVICE_UNAVAILABLE, reason, e.getMessage());
        d.setProperty("retryAfterMs", e.retryAfterMs());
        return ResponseEntity.status(503).header("Retry-After", Long.toString((e.retryAfterMs() + 999) / 1000)).body(d);
    }

    @ExceptionHandler
    ProblemDetail unknown(UnknownTagException e) {
        return problem(HttpStatus.NOT_FOUND, "unknown-series", e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail invalid(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, "invalid-request", e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail store(DataAccessException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "store-unreachable", "the database does not answer");
    }

    private static ProblemDetail problem(HttpStatus status, String type, String detail) {
        ProblemDetail d = ProblemDetail.forStatusAndDetail(status, detail);
        d.setType(URI.create("urn:problem:ids:" + type));
        d.setTitle(type.replace('-', ' '));
        return d;
    }
}
