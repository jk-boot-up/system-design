package com.jkbootup.exchange.net;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;

/**
 * The first 64 bytes on every connection: who calls, in which role, and proof that the caller knows the shared secret. The time inside the signed part
 * makes a recorded greeting useless after half a minute.
 *
 * @param number1 for a feed: the first event wanted; for a standby: the last command it has
 * @param number2 for a standby: the epoch of that command in the high half
 */
public record Hello(byte role, int account, long number1, long number2) {
    public static final int BYTES = 64;
    /** One member's orders and private reports. */
    public static final byte ORDERS = 1;
    /** The gateway: orders of any account and administration. It reads the answers from the feed. */
    public static final byte GATEWAY = 2;
    /** All events from a number on, without end. */
    public static final byte FEED = 3;
    public static final byte STANDBY = 4;

    private static final int MAGIC = 0x4A4B5845;
    private static final long TOLERANCE_MS = 30_000;

    public byte[] encode(String secret, long nowMillis) {
        ByteBuffer b = ByteBuffer.allocate(BYTES).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(MAGIC).put(role).put(new byte[3]).putInt(account).putInt(0).putLong(number1).putLong(number2);
        // 32 bytes so far: 8 for the time, 24 for the shortened signature
        b.putLong(nowMillis);
        b.put(sign(secret, b.array(), 40), 0, 24);
        return b.array();
    }

    /** @return null when the greeting is not acceptable, without saying why: the caller learns nothing it could use */
    public static Hello decode(byte[] bytes, String secret, long nowMillis) {
        ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt(0) != MAGIC || Math.abs(nowMillis - b.getLong(32)) > TOLERANCE_MS) return null;
        byte[] theirs = new byte[24], ours = new byte[24];
        b.get(40, theirs);
        System.arraycopy(sign(secret, bytes, 40), 0, ours, 0, 24);
        if (!MessageDigest.isEqual(theirs, ours)) return null;
        return new Hello(b.get(4), b.getInt(8), b.getLong(16), b.getLong(24));
    }

    private static byte[] sign(String secret, byte[] data, int length) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update(data, 0, length);
            return mac.doFinal();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
