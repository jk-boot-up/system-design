package com.jkbootup.exchange.gateway.wire;

/** Short ways to write events in tests. */
public final class Events {
    private Events() {}

    public static Wire.Event accepted(long seq, long id, int account, int client, boolean buy, int price, int quantity, boolean last) {
        return new Wire.Event(seq, id, at(seq), id, 0, account, 0, price, quantity, quantity, client, 0, 0, Wire.ACCEPTED, buy, (byte) 0, (byte) (last ? 1 : 0));
    }

    public static Wire.Event trade(long seq, long command, long taker, int takerAccount, int takerLeft, long maker, int makerAccount, int makerLeft, boolean buy, int price, int quantity) {
        return new Wire.Event(seq, command, at(seq), taker, maker, takerAccount, makerAccount, price, quantity, takerLeft, 1, makerLeft, 0, Wire.TRADE, buy, (byte) 0, (byte) 0);
    }

    public static Wire.Event level(long seq, long command, boolean buy, int price, int quantity, int orders) {
        return new Wire.Event(seq, command, at(seq), 0, 0, 0, 0, price, quantity, orders, 0, 0, 0, Wire.LEVEL, buy, (byte) 0, (byte) 1);
    }

    public static Wire.Event of(long seq, long command, byte type, long orderId, int account, int client, int price, int quantity, int reason, int flags) {
        return new Wire.Event(seq, command, at(seq), orderId, 0, account, 0, price, quantity, quantity, client, 0, 0, type, true, (byte) reason, (byte) flags);
    }

    public static Wire.Event deposited(long seq, int account, int symbol, long amount) {
        return new Wire.Event(seq, seq, at(seq), 0, amount, account, 0, 0, 0, 0, -1, 0, symbol, Wire.DEPOSITED, true, (byte) 0, (byte) 1);
    }

    private static long at(long seq) {
        return 1_800_000_000_000_000_000L + seq * 1_000_000_000L;
    }

    static byte[] bytes(Wire.Event e) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(Wire.EVENT).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.putLong(e.seq()).putLong(e.command()).putLong(e.ts()).putLong(e.orderId()).putLong(e.otherOrderId()).putInt(e.account()).putInt(e.otherAccount()).putInt(e.price());
        b.putInt(e.quantity()).putInt(e.remaining()).putInt(e.clientOrderId()).putInt(e.otherRemaining()).putShort((short) e.symbol()).put(e.type()).put((byte) (e.buy() ? 1 : 2));
        b.put(e.reason()).put(e.flags());
        java.util.zip.CRC32C c = new java.util.zip.CRC32C();
        c.update(b.array(), 0, 76);
        b.putInt(76, (int) c.getValue());
        return b.array();
    }
}
