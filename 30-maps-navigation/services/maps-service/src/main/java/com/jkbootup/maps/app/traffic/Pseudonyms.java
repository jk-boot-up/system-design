package com.jkbootup.maps.app.traffic;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/**
 * Replaces a vehicle's name by a number that is different every day and cannot be traced back without the key. The positions of one trip belong
 * together; those of Monday and Tuesday do not.
 */
final class Pseudonyms {
    private final SecretKeySpec key;

    Pseudonyms(byte[] secret) { this.key = new SecretKeySpec(secret, "HmacSHA256"); }

    long of(String vehicleId, long atMillis) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(ByteBuffer.allocate(8).putLong(Math.floorDiv(atMillis, 86_400_000L)).array());
            return ByteBuffer.wrap(mac.doFinal(vehicleId.getBytes(StandardCharsets.UTF_8))).getLong();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
