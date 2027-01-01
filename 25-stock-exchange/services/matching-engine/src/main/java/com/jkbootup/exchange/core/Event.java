package com.jkbootup.exchange.core;

import java.nio.ByteBuffer;

/** One fact the exchange produced. 80 bytes, numbered without gaps, so event n sits at byte 80 × (n − 1) of the event log. Reused like {@link Command}. */
public final class Event {
    public static final int BYTES = 80;

    public static final byte ACCEPTED = 1, REJECTED = 2, TRADE = 3, CANCELED = 4, REPLACED = 5, LEVEL = 6, DEPOSITED = 7, HALTED = 8, RESUMED = 9;
    /** Answers to a login; they never enter the event log. */
    public static final byte WELCOME = 30, REFUSED = 31;

    /** Set on the last event of a command: whoever waits for the command now knows everything about it. */
    public static final byte LAST = 1;
    /** The command was seen before; nothing changed. */
    public static final byte REPEATED = 2;
    /** A replace that kept its place in the queue. */
    public static final byte KEPT_PRIORITY = 4;

    public long eventSeq;
    public long commandSeq;
    public long ts;
    /** The order of the command; the incoming order in a trade. */
    public long orderId;
    /** The resting order in a trade; the amount of a deposit. */
    public long otherOrderId;
    public int account;
    public int otherAccount;
    public int price;
    /** Traded, accepted or cancelled quantity; the total at the price for LEVEL. */
    public int quantity;
    /** What is still open of the incoming order; the number of orders at the price for LEVEL. */
    public int remaining;
    public int clientOrderId;
    /** What is still open of the resting order after a trade. */
    public int otherRemaining;
    public int symbol;
    public byte type;
    public byte side;
    public byte reason;
    public byte flags;

    public void clear() {
        eventSeq = commandSeq = ts = orderId = otherOrderId = 0;
        account = otherAccount = price = quantity = remaining = clientOrderId = otherRemaining = symbol = 0;
        type = side = reason = flags = 0;
    }

    public boolean last() {
        return (flags & LAST) != 0;
    }

    public void encode(ByteBuffer b, int at, Crc crc) {
        b.putLong(at, eventSeq).putLong(at + 8, commandSeq).putLong(at + 16, ts).putLong(at + 24, orderId).putLong(at + 32, otherOrderId);
        b.putInt(at + 40, account).putInt(at + 44, otherAccount).putInt(at + 48, price).putInt(at + 52, quantity);
        b.putInt(at + 56, remaining).putInt(at + 60, clientOrderId).putInt(at + 64, otherRemaining).putShort(at + 68, (short) symbol);
        b.put(at + 70, type).put(at + 71, side).put(at + 72, reason).put(at + 73, flags).putShort(at + 74, (short) 0);
        b.putInt(at + 76, crc.of(b, at, 76));
    }

    public boolean decode(ByteBuffer b, int at, Crc crc) {
        eventSeq = b.getLong(at);
        commandSeq = b.getLong(at + 8);
        ts = b.getLong(at + 16);
        orderId = b.getLong(at + 24);
        otherOrderId = b.getLong(at + 32);
        account = b.getInt(at + 40);
        otherAccount = b.getInt(at + 44);
        price = b.getInt(at + 48);
        quantity = b.getInt(at + 52);
        remaining = b.getInt(at + 56);
        clientOrderId = b.getInt(at + 60);
        otherRemaining = b.getInt(at + 64);
        symbol = b.getShort(at + 68);
        type = b.get(at + 70);
        side = b.get(at + 71);
        reason = b.get(at + 72);
        flags = b.get(at + 73);
        return b.getInt(at + 76) == crc.of(b, at, 76);
    }

    /** Turns a trade round so that its owner reads it as "my order, their order", then hides who the other side was. */
    public void seenByMaker() {
        long o = orderId; orderId = otherOrderId; otherOrderId = o;
        int a = account; account = otherAccount; otherAccount = a;
        int r = remaining; remaining = otherRemaining; otherRemaining = r;
        side = side == Rules.BUY ? Rules.SELL : Rules.BUY;
        clientOrderId = 0;
    }

    public void hideCounterparty() {
        otherAccount = 0;
        otherOrderId = 0;
        otherRemaining = 0;
    }

    @Override
    public String toString() {
        return switch (type) {
            case ACCEPTED -> "accepted #" + orderId + " " + side() + " " + quantity + "@" + price;
            case REJECTED -> "rejected " + Reason.name(reason) + ((flags & REPEATED) != 0 ? " (repeated, #" + orderId + ")" : "");
            case TRADE -> "trade " + quantity + "@" + price + " #" + orderId + " with #" + otherOrderId;
            case CANCELED -> "canceled #" + orderId + " " + quantity + " " + Reason.name(reason);
            case REPLACED -> "replaced #" + orderId + " " + quantity + "@" + price + ((flags & KEPT_PRIORITY) != 0 ? " keeps its place" : "");
            case LEVEL -> "level " + side() + " " + price + " = " + quantity + " in " + remaining;
            case DEPOSITED -> "deposited " + otherOrderId;
            case HALTED -> "halted " + symbol;
            case RESUMED -> "resumed " + symbol;
            default -> "event type " + type;
        };
    }

    private String side() {
        return side == Rules.BUY ? "buy" : "sell";
    }
}
