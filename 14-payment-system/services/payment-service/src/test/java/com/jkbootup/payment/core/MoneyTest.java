package com.jkbootup.payment.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MoneyTest {
    @ParameterizedTest
    @CsvSource({"1250,EUR,12.50 EUR", "1250,JPY,1250 JPY", "1250,KWD,1.250 KWD", "-5,EUR,-0.05 EUR"})
    void theCurrencyDecidesWhereTheDecimalPointIs(long minor, String currency, String shown) { assertThat(Money.of(minor, currency).display()).isEqualTo(shown); }

    @Test void currenciesAreNeverMixed() {
        assertThatThrownBy(() -> Money.of(1, "EUR").plus(Money.of(1, "USD"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Money.of(1, "EURO")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void overflowIsAnErrorAndNotANegativeAmount() {
        assertThatThrownBy(() -> Money.of(Long.MAX_VALUE, "EUR").plus(Money.of(1, "EUR"))).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> Money.of(Long.MAX_VALUE, "EUR").basisPoints(20_000)).isInstanceOf(ArithmeticException.class);
    }

    @ParameterizedTest
    @CsvSource({"10000,290,290", "50,100,0", "150,100,2", "250,100,2", "350,100,4", "-150,100,-2"})
    void halvesGoToTheEvenNeighbour(long amount, int bps, long share) { assertThat(Money.of(amount, "EUR").basisPoints(bps).minor()).isEqualTo(share); }

    @Test void halfToEvenDoesNotDrift() {
        // 1 percent of 50, 150, 250 ... is always exactly a half. Rounding all of them up would give away 0.5 each time.
        long exactTimesTwo = 0, rounded = 0;
        for (long a = 50; a < 100_000; a += 100) { exactTimesTwo += a * 2 / 100; rounded += Money.of(a, "EUR").basisPoints(100).minor(); }
        assertThat(rounded * 2).isEqualTo(exactTimesTwo);
    }
}
