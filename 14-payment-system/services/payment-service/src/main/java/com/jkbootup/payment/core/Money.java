package com.jkbootup.payment.core;

import java.math.BigInteger;
import java.util.Currency;
import java.util.Objects;

/**
 * An amount in the smallest unit of its currency: 12.50 EUR is 1250, 1250 JPY is 1250, 1.250 KWD is 1250.
 *
 * <p>A long, never a double: 0.1 + 0.2 is not 0.3 in binary floating point, and a ledger that is off by one unit in a million
 * payments cannot be told apart from a ledger that is wrong. All arithmetic is exact and fails loudly on overflow.
 */
public record Money(long minor, String currency) implements Comparable<Money> {
    public Money {
        Objects.requireNonNull(currency, "currency");
        Currency.getInstance(currency);        // IllegalArgumentException for a code that ISO 4217 does not have
    }

    public static Money of(long minor, String currency) { return new Money(minor, currency); }
    public static Money zero(String currency) { return new Money(0, currency); }

    public Money plus(Money other) { return new Money(Math.addExact(minor, same(other).minor), currency); }
    public Money minus(Money other) { return new Money(Math.subtractExact(minor, same(other).minor), currency); }
    public Money negated() { return new Money(Math.negateExact(minor), currency); }
    public boolean isPositive() { return minor > 0; }
    public boolean isZero() { return minor == 0; }

    /**
     * A share in basis points (1/100 of a percent), rounded half to even. Half-even has no drift: over many payments the halves
     * go up as often as down, while half-up always favours the side that takes the fee.
     */
    public Money basisPoints(int bps) {
        BigInteger product = BigInteger.valueOf(minor).multiply(BigInteger.valueOf(bps));
        return new Money(new java.math.BigDecimal(product).movePointLeft(4).setScale(0, java.math.RoundingMode.HALF_EVEN).longValueExact(), currency);
    }

    /** For people. The exponent comes from the currency: EUR has two decimals, JPY none, KWD three. */
    public String display() {
        int digits = Currency.getInstance(currency).getDefaultFractionDigits();
        return java.math.BigDecimal.valueOf(minor, Math.max(0, digits)).toPlainString() + " " + currency;
    }

    private Money same(Money other) {
        if (!currency.equals(other.currency)) throw new IllegalArgumentException("cannot mix " + currency + " and " + other.currency);
        return other;
    }

    @Override public int compareTo(Money other) { return Long.compare(minor, same(other).minor); }
}
