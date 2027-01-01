package com.jkbootup.judge.api;

import com.jkbootup.judge.service.Problem;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Every refusal is an RFC 9457 problem document. The type is stable and made for programs, the detail is made for people. */
@RestControllerAdvice
class Errors extends ResponseEntityExceptionHandler {
    @ExceptionHandler(Problem.class)
    ResponseEntity<ProblemDetail> refused(Problem p) {
        ProblemDetail d = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(p.status()), p.getMessage());
        d.setType(URI.create("urn:online-judge:" + p.code()));
        var answer = ResponseEntity.status(p.status());
        if (p.status() == 429) answer.header("Retry-After", "2");
        return answer.body(d);
    }
}
