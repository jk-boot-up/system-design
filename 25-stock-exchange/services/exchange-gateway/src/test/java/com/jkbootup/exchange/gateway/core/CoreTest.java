package com.jkbootup.exchange.gateway.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CoreTest {
    @Test
    void amountsAreExact() {
        assertThat(Money.cents("0.07")).isEqualTo(7);
        assertThat(Money.cents("101.2")).isEqualTo(10_120);
        assertThat(Money.cents("90000000000000")).isEqualTo(9_000_000_000_000_000L);
        assertThat(Money.text(10_005)).isEqualTo("100.05");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "-1", "1.005", "1e5", "1,5", " 1", "99999999999999999999", "NaN"})
    void anythingElseIsNotAnAmount(String text) {
        assertThatThrownBy(() -> Money.cents(text)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void candlesAreTheSameHoweverTheTradesAreGrouped() {
        SplittableRandom r = new SplittableRandom(8);
        List<Candle> single = new ArrayList<>();
        long second = 1_800_000_000L;
        for (int i = 0; i < 3_000; i++) single.add(Candle.of(second += r.nextInt(12), 60, r.nextInt(900, 1_100), r.nextInt(1, 50)));
        List<Candle> minutes = Candle.widen(single, 60), hours = Candle.widen(minutes, 3_600);
        assertThat(hours).isEqualTo(Candle.widen(single, 3_600)).isEqualTo(Candle.widen(Candle.widen(minutes, 300), 3_600));
        assertThat(hours.stream().mapToLong(Candle::volume).sum()).isEqualTo(single.stream().mapToLong(Candle::volume).sum());
        assertThat(minutes).allSatisfy(c -> assertThat(c.low()).isLessThanOrEqualTo(Math.min(c.open(), c.close())));
    }

    @Test
    void aMinuteWithoutTradesIsNotInvented() {
        assertThat(Candle.widen(List.of(Candle.of(0, 60, 10, 1), Candle.of(185, 60, 12, 1)), 60)).extracting(Candle::startSecond).containsExactly(0L, 180L);
    }

    @Test
    void theBookShowsTheBestPricesFirstAndForgetsEmptyOnes() {
        PublicBook b = new PublicBook(1_000);
        b.level(1, true, 998, 5, 1);
        b.level(2, true, 999, 7, 2);
        b.level(3, false, 1_002, 1, 1);
        b.level(4, false, 1_001, 4, 1);
        b.level(5, true, 998, 0, 0);
        b.level(5, true, 998, 0, 0);
        PublicBook.View v = b.view(1);
        assertThat(v.bids()).containsExactly(new PublicBook.Level(999, 7, 2));
        assertThat(v.asks()).containsExactly(new PublicBook.Level(1_001, 4, 1));
        assertThat(b.view(9).bids()).hasSize(1);
        assertThat(v.event()).isEqualTo(5);
    }

    @Test
    void aTokenCannotBeChangedOrUsedLate() {
        Tokens t = new Tokens("one-secret-of-thirty-two-characters!");
        String token = t.issue(new Tokens.Caller(12, false), 1_000);
        assertThat(t.check(token, 999)).isEqualTo(new Tokens.Caller(12, false));
        assertThat(t.check(token, 1_000)).isNull();
        assertThat(t.check(token.replace("12.member", "12.op"), 999)).isNull();
        assertThat(t.check(token.replaceFirst("12", "13"), 999)).isNull();
        assertThat(t.check("nonsense", 1)).isNull();
        assertThat(t.check(null, 1)).isNull();
        assertThat(new Tokens("another-secret-of-thirty-two-chars!!").check(token, 999)).isNull();
    }
}
