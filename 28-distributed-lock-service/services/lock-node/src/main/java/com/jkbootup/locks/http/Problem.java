package com.jkbootup.locks.http;

import java.util.LinkedHashMap;
import java.util.Map;

/** An error answer in the form of RFC 9457, with a short code that programs can rely on. */
final class Problem extends RuntimeException {
    final int status;
    final String code;
    final Map<String, Object> more = new LinkedHashMap<>();

    Problem(int status, String code, String detail) {
        super(detail, null, false, false);
        this.status = status;
        this.code = code;
    }

    Problem with(String name, Object value) {
        more.put(name, value);
        return this;
    }

    Map<String, Object> body() {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("type", "urn:problem:locks:" + code);
        b.put("title", code.replace('-', ' '));
        b.put("status", status);
        b.put("code", code);
        b.put("detail", getMessage());
        b.putAll(more);
        return b;
    }
}
