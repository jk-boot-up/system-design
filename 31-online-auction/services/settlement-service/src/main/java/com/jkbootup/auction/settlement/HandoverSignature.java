package com.jkbootup.auction.settlement;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Checks that an order really comes from the auction service and is not an old one sent again by someone who listened. */
public final class HandoverSignature {
    private static final long TOLERANCE_SECONDS = 300;

    private final byte[] secret;
    private final Clock clock;

    public HandoverSignature(String secret, Clock clock) {
        if (secret == null || secret.length() < 32) throw new IllegalStateException("settlement.handover-secret needs at least 32 characters");
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    public boolean valid(String time, String signature, String body) {
        if (time == null || signature == null) return false;
        try {
            if (Math.abs(clock.instant().getEpochSecond() - Long.parseLong(time)) > TOLERANCE_SECONDS) return false;
            return MessageDigest.isEqual(HexFormat.of().parseHex(signature), mac(time + "." + body));
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    public String sign(String time, String body) { return HexFormat.of().formatHex(mac(time + "." + body)); }

    private byte[] mac(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
