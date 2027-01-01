package com.jkbootup.exchange.gateway.core;

import java.math.BigDecimal;

/** Prices are text outside and whole cents inside. No floating point number ever holds money. */
public final class Money {
    private Money() {}

    /** @throws IllegalArgumentException when the text is not a price with at most two decimal places */
    public static long cents(String text) {
        try {
            if (text == null || text.length() > 20 || !text.matches("\\d+(\\.\\d{1,2})?")) throw new NumberFormatException();
            return new BigDecimal(text).movePointRight(2).longValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            throw new IllegalArgumentException("'" + text + "' is not an amount like 101.25");
        }
    }

    public static String text(long cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
    }
}
