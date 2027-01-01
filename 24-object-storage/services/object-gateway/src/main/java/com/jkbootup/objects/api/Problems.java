package com.jkbootup.objects.api;

import com.jkbootup.objects.core.MemoryBudget;
import com.jkbootup.objects.core.SigV4;
import com.jkbootup.objects.service.ApiException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Errors as problem details (RFC 9457) with the code that S3 clients know. */
@RestControllerAdvice
class Problems {
    private static final Logger LOG = LoggerFactory.getLogger(Problems.class);

    @ExceptionHandler
    ResponseEntity<ProblemDetail> api(ApiException e) { return answer(e.status, e.code, e.getMessage()); }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> signature(SigV4.Invalid e) { return answer(e.code.startsWith("Invalid") ? 400 : 403, e.code, e.getMessage()); }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> busy(MemoryBudget.Exhausted e) { return answer(503, "SlowDown", e.getMessage()); }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ProblemDetail> metadata(RuntimeException e) {
        LOG.error("metadata store: {}", e.getMessage());
        return answer(503, "ServiceUnavailable", "the metadata store does not answer; try again");
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> data(IOException e, HttpServletResponse response) throws IOException {
        LOG.warn("request ended early: {}", e.getMessage());
        // Once bytes of the object are out, the only honest signal is a broken connection: the client counts fewer bytes than Content-Length announced.
        if (response.isCommitted()) throw e;
        response.reset();
        return answer(503, "ServiceUnavailable", "the data cannot be read at the moment; try again");
    }

    @ExceptionHandler({IllegalArgumentException.class, tools.jackson.core.JacksonException.class})
    ResponseEntity<ProblemDetail> invalid(Exception e) { return answer(400, "InvalidArgument", "a value in the request cannot be read"); }

    private static ResponseEntity<ProblemDetail> answer(int status, String code, String message) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), message);
        p.setTitle(code);
        p.setProperty("code", code);
        var b = ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (status == 503) b.header(HttpHeaders.RETRY_AFTER, "2");
        return b.body(p);
    }
}
