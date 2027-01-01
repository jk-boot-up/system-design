package com.jkbootup.exchange.core;

/** Why an order was refused or cancelled. Bytes, not an enum, because they are written to disk: a number here never changes its meaning. */
public final class Reason {
    public static final byte NONE = 0, BAD_REQUEST = 1, UNKNOWN_SYMBOL = 2, INSUFFICIENT_FUNDS = 3, INSUFFICIENT_SHARES = 4, PRICE_BAND = 5,
            WOULD_CROSS = 6, CANNOT_FILL = 7, HALTED = 8, UNKNOWN_ORDER = 9, BOOK_FULL = 10, TOO_LARGE = 11, DUPLICATE = 12,
            BY_OWNER = 20, NOT_FILLED = 21, SELF_TRADE = 22, VOLATILITY = 23,
            NOT_PRIMARY = 40, BAD_LOGIN = 41;

    private Reason() {}

    public static String name(byte r) {
        return switch (r) {
            case NONE -> "NONE";
            case BAD_REQUEST -> "BAD_REQUEST";
            case UNKNOWN_SYMBOL -> "UNKNOWN_SYMBOL";
            case INSUFFICIENT_FUNDS -> "INSUFFICIENT_FUNDS";
            case INSUFFICIENT_SHARES -> "INSUFFICIENT_SHARES";
            case PRICE_BAND -> "PRICE_BAND";
            case WOULD_CROSS -> "WOULD_CROSS";
            case CANNOT_FILL -> "CANNOT_FILL";
            case HALTED -> "HALTED";
            case UNKNOWN_ORDER -> "UNKNOWN_ORDER";
            case BOOK_FULL -> "BOOK_FULL";
            case TOO_LARGE -> "TOO_LARGE";
            case DUPLICATE -> "DUPLICATE";
            case BY_OWNER -> "BY_OWNER";
            case NOT_FILLED -> "NOT_FILLED";
            case SELF_TRADE -> "SELF_TRADE";
            case VOLATILITY -> "VOLATILITY";
            case NOT_PRIMARY -> "NOT_PRIMARY";
            case BAD_LOGIN -> "BAD_LOGIN";
            default -> "REASON_" + r;
        };
    }
}
