package com.jkbootup.exchange.core;

import java.nio.ByteBuffer;

/**
 * One instruction to the exchange, and the only thing that can change its state. The same 64 bytes travel on the wire, sit in the ring buffer,
 * are written to the journal and are sent to the standby, so nothing is translated on the way.
 *
 * <p>The object is mutable on purpose: each thread owns one and fills it again for every record, so the hot path makes no garbage.
 */
public final class Command {
    public static final int BYTES = 64;

    // types that change the state machine
    public static final byte NEW = 1, CANCEL = 2, REPLACE = 3, DEPOSIT = 4, HALT = 5, RESUME = 6;
    // types used only between primary and standby; they never reach the journal
    public static final byte HEARTBEAT = 20, CHECK = 21, TRUNCATE = 22;

    /** The sequence number, given by the sequencer. Before that the field carries the arrival time, so latency needs no extra memory. */
    public long seq;
    /** Nanoseconds since 1970, given by the sequencer. Matching never reads a clock: a replay must see the same time. */
    public long ts;
    /** The order to cancel or replace. A new order gets its own sequence number as its id. */
    public long orderId;
    /** Cents or shares, for deposits. */
    public long amount;
    public int account;
    /** Chosen by the client, never zero; the same number sent twice is the same order. */
    public int clientOrderId;
    /** In ticks of one cent. */
    public int price;
    public int quantity;
    /** Which leadership wrote this record; decides what a returning node must throw away. */
    public int epoch;
    public int symbol;
    public byte type;
    public byte side;
    public byte kind;

    public void clear() {
        seq = ts = orderId = amount = 0;
        account = clientOrderId = price = quantity = epoch = symbol = 0;
        type = side = kind = 0;
    }

    public void encode(ByteBuffer b, int at, Crc crc) {
        b.putLong(at, seq).putLong(at + 8, ts).putLong(at + 16, orderId).putLong(at + 24, amount);
        b.putInt(at + 32, account).putInt(at + 36, clientOrderId).putInt(at + 40, price).putInt(at + 44, quantity).putInt(at + 48, epoch);
        b.putShort(at + 52, (short) symbol).put(at + 54, type).put(at + 55, side).put(at + 56, kind);
        b.put(at + 57, (byte) 0).putShort(at + 58, (short) 0);
        b.putInt(at + 60, crc.of(b, at, 60));
    }

    /** Fills this object; false when the checksum does not fit the bytes. */
    public boolean decode(ByteBuffer b, int at, Crc crc) {
        seq = b.getLong(at);
        ts = b.getLong(at + 8);
        orderId = b.getLong(at + 16);
        amount = b.getLong(at + 24);
        account = b.getInt(at + 32);
        clientOrderId = b.getInt(at + 36);
        price = b.getInt(at + 40);
        quantity = b.getInt(at + 44);
        epoch = b.getInt(at + 48);
        symbol = b.getShort(at + 52);
        type = b.get(at + 54);
        side = b.get(at + 55);
        kind = b.get(at + 56);
        return b.getInt(at + 60) == crc.of(b, at, 60);
    }

    public void copyFrom(Command o) {
        seq = o.seq; ts = o.ts; orderId = o.orderId; amount = o.amount;
        account = o.account; clientOrderId = o.clientOrderId; price = o.price; quantity = o.quantity;
        epoch = o.epoch; symbol = o.symbol; type = o.type; side = o.side; kind = o.kind;
    }

    // ---- short forms, used by tests, the load generator and tools ----
    public static Command order(int account, int clientOrderId, int symbol, byte side, byte kind, int price, int quantity) {
        Command c = new Command();
        c.type = NEW; c.account = account; c.clientOrderId = clientOrderId; c.symbol = symbol;
        c.side = side; c.kind = kind; c.price = price; c.quantity = quantity;
        return c;
    }

    public static Command cancel(int account, int symbol, long orderId) {
        Command c = new Command();
        c.type = CANCEL; c.account = account; c.symbol = symbol; c.orderId = orderId;
        return c;
    }

    public static Command replace(int account, int clientOrderId, int symbol, long orderId, int price, int quantity) {
        Command c = new Command();
        c.type = REPLACE; c.account = account; c.clientOrderId = clientOrderId; c.symbol = symbol;
        c.orderId = orderId; c.price = price; c.quantity = quantity;
        return c;
    }

    /** @param symbol the instrument whose shares arrive, or {@link Rules#CASH} for money in cents */
    public static Command deposit(int account, int reference, int symbol, long amount) {
        Command c = new Command();
        c.type = DEPOSIT; c.account = account; c.clientOrderId = reference; c.symbol = symbol; c.amount = amount;
        return c;
    }

    public static Command admin(byte type, int symbol) {
        Command c = new Command();
        c.type = type; c.symbol = symbol;
        return c;
    }
}
