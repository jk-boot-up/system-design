package com.jkbootup.maps.app.shared;

import com.jkbootup.maps.app.MapsProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Lets only operators change the world. Compared in constant time, so that the answer's delay says nothing about the secret. */
@Component
public class OperatorGate {
    private final byte[] expected;

    OperatorGate(MapsProperties p) {
        this.expected = p.operatorToken().getBytes(StandardCharsets.UTF_8);
        if (expected.length > 0 && expected.length < 16) throw new IllegalStateException("maps.operator-token needs at least 16 characters");
    }

    public void check(String authorization) {
        String given = authorization != null && authorization.startsWith("Bearer ") ? authorization.substring(7) : "";
        if (expected.length == 0 || !MessageDigest.isEqual(expected, given.getBytes(StandardCharsets.UTF_8)))
            throw new ApiException(HttpStatus.UNAUTHORIZED, "operator-only", "This call needs the operator's token.");
    }
}
