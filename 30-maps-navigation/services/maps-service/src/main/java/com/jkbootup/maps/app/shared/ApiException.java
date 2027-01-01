package com.jkbootup.maps.app.shared;

import org.springframework.http.HttpStatus;

/** An answer that is not a success, on purpose. The code is stable and may be used by programs; the text is for people. */
public final class ApiException extends RuntimeException {
    public final HttpStatus status;
    public final String code;

    public ApiException(HttpStatus status, String code, String detail) {
        super(detail);
        this.status = status;
        this.code = code;
    }
}
