package com.jkbootup.scheduler.api;

import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** An answer in the RFC 9457 problem format. The type is stable, so a client can act on it without reading English. */
class ApiProblem extends ErrorResponseException {
    ApiProblem(HttpStatus status, String type, String detail) { super(status, of(status, type, detail), null); }

    static ProblemDetail of(HttpStatus status, String type, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(status, detail);
        p.setType(URI.create("urn:problem:scheduler:" + type));
        return p;
    }

    static ApiProblem invalid(String detail) { return new ApiProblem(HttpStatus.UNPROCESSABLE_CONTENT, "invalid-request", detail); }
    static ApiProblem missing(String what) { return new ApiProblem(HttpStatus.NOT_FOUND, "not-found", "no such " + what); }
}
