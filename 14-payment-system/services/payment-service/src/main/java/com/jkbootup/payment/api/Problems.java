package com.jkbootup.payment.api;

import com.jkbootup.payment.core.PaymentState;
import com.jkbootup.payment.provider.ProviderGateway;
import com.jkbootup.payment.service.ApiException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Every error is an RFC 9457 problem document with a stable {@code code}. Internal details stay in the log. */
@RestControllerAdvice
class Problems extends ResponseEntityExceptionHandler {
    @ExceptionHandler ResponseEntity<ProblemDetail> api(ApiException e) { return problem(e.status(), e.code(), e.getMessage()); }
    @ExceptionHandler ResponseEntity<ProblemDetail> refused(PaymentState.Refused e) { return problem(e.code().equals("amount_out_of_range") ? 422 : 409, e.code(), e.getMessage()); }
    @ExceptionHandler ResponseEntity<ProblemDetail> report(ProviderGateway.ReportUnavailable e) { return problem(503, "report_unavailable", e.getMessage()); }

    /** No database, no payment: we refuse before the provider is asked, so trying again is safe. */
    @ExceptionHandler({CannotCreateTransactionException.class, DataAccessResourceFailureException.class})
    ResponseEntity<ProblemDetail> database(Exception e) {
        logger.warn("database not available: " + e.getMessage());
        return problem(503, "temporarily_unavailable", "try again with the same Idempotency-Key");
    }

    @Override protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException e, org.springframework.http.HttpHeaders h, org.springframework.http.HttpStatusCode s, org.springframework.web.context.request.WebRequest r) {
        ProblemDetail p = detail(400, "unreadable_body", "the body is not the JSON this address expects");   // without the parser's text, which would quote the input
        return ResponseEntity.badRequest().body(p);
    }

    private static ResponseEntity<ProblemDetail> problem(int status, String code, String message) { return ResponseEntity.status(status).body(detail(status, code, message)); }
    private static ProblemDetail detail(int status, String code, String message) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), message);
        p.setProperty("code", code);
        return p;
    }
}
