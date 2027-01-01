package com.jkbootup.exchange.gateway.wire;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.zip.CRC32C;

/** The engine's fixed-size records, as documented in the API catalogue. Little-endian; the last four bytes are a CRC-32C of the rest. */
public final class Wire {
    public static final int COMMAND = 64, EVENT = 80;
    public static final byte NEW = 1, CANCEL = 2, REPLACE = 3, DEPOSIT = 4, HALT = 5, RESUME = 6;
    public static final byte ACCEPTED = 1, REJECTED = 2, TRADE = 3, CANCELED = 4, REPLACED = 5, LEVEL = 6, DEPOSITED = 7, HALTED = 8, RESUMED = 9, WELCOME = 30;
    public static final byte ROLE_GATEWAY = 2, ROLE_FEED = 3;
    public static final int CASH = -1;
    private static final String[] REASONS = new String[64];

    static {
        String[] names = {"NONE", "BAD_REQUEST", "UNKNOWN_SYMBOL", "INSUFFICIENT_FUNDS", "INSUFFICIENT_SHARES", "PRICE_BAND", "WOULD_CROSS", "CANNOT_FILL", "HALTED",
                "UNKNOWN_ORDER", "BOOK_FULL", "TOO_LARGE", "DUPLICATE"};
        System.arraycopy(names, 0, REASONS, 0, names.length);
        REASONS[20] = "BY_OWNER";
        REASONS[21] = "NOT_FILLED";
        REASONS[22] = "SELF_TRADE";
        REASONS[23] = "VOLATILITY";
        REASONS[40] = "NOT_PRIMARY";
        REASONS[41] = "BAD_LOGIN";
    }

    private Wire() {}

    public static String reason(int r) {
        return r >= 0 && r < REASONS.length && REASONS[r] != null ? REASONS[r] : "REASON_" + r;
    }

    public enum Kind { LIMIT, POST_ONLY, IOC, FOK, MARKET }

    public record Command(byte type, int account, int clientOrderId, int symbol, boolean buy, Kind kind, int price, int quantity, long orderId, long amount) {
        public byte[] bytes() {
            ByteBuffer b = ByteBuffer.allocate(COMMAND).order(ByteOrder.LITTLE_ENDIAN);
            b.putLong(16, orderId).putLong(24, amount).putInt(32, account).putInt(36, clientOrderId).putInt(40, price).putInt(44, quantity);
            b.putShort(52, (short) symbol).put(54, type).put(55, (byte) (buy ? 1 : 2)).put(56, (byte) (kind == null ? 0 : kind.ordinal() + 1));
            b.putInt(60, crc(b.array(), 60));
            return b.array();
        }
    }

    public record Event(long seq, long command, long ts, long orderId, long otherOrderId, int account, int otherAccount, int price, int quantity, int remaining,
                        int clientOrderId, int otherRemaining, int symbol, byte type, boolean buy, byte reason, byte flags) {
        public boolean last() { return (flags & 1) != 0; }
        public boolean repeated() { return (flags & 2) != 0; }

        /** @throws IllegalStateException when the bytes were damaged on the way */
        public static Event of(byte[] bytes) {
            ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            if (b.getInt(76) != crc(bytes, 76)) throw new IllegalStateException("damaged event");
            return new Event(b.getLong(0), b.getLong(8), b.getLong(16), b.getLong(24), b.getLong(32), b.getInt(40), b.getInt(44), b.getInt(48), b.getInt(52), b.getInt(56),
                    b.getInt(60), b.getInt(64), b.getShort(68), b.get(70), b.get(71) == 1, b.get(72), b.get(73));
        }
    }

    private static int crc(byte[] b, int length) {
        CRC32C c = new CRC32C();
        c.update(b, 0, length);
        return (int) c.getValue();
    }

    public static byte[] hello(byte role, long fromEvent, String secret, long nowMillis) {
        ByteBuffer b = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0, 0x4A4B5845).put(4, role).putLong(16, fromEvent).putLong(32, nowMillis);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update(b.array(), 0, 40);
            b.put(40, mac.doFinal(), 0, 24);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        return b.array();
    }
}
