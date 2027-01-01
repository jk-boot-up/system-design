package com.jkbootup.adclicks.aggregator.core;

import static com.jkbootup.adclicks.aggregator.core.Clicks.T0;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AdjudicatorTest {
    private final Adjudicator rules = new Adjudicator(Rules.DEFAULT);

    @Test
    void theSameImpressionIsBilledOnce() {
        Click c = Clicks.at("i1", "acme.shoes", "anna", T0);
        assertThat(rules.judge(c)).isEqualTo(Verdict.VALID);
        assertThat(rules.judge(c)).isEqualTo(Verdict.DUPLICATE);
        assertThat(rules.judge(Clicks.received(c, T0 + 13 * 60_000))).isEqualTo(Verdict.DUPLICATE);
    }

    @ParameterizedTest
    @CsvSource({"149, TOO_FAST", "150, VALID", "600000, VALID", "600001, STALE_IMPRESSION"})
    void theTimeBetweenImpressionAndClickHasLimits(long afterMs, Verdict expected) {
        Click c = new Click("i", "acme.shoes", "anna", "ip", Clicks.PHONE, T0, T0 + afterMs, T0 + afterMs, 1);
        assertThat(rules.judge(c)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Googlebot/2.1", "HeadlessChrome", "curl/8.5", "python-requests/2.32"})
    void crawlersAreNotBilled(String agent) {
        assertThat(rules.judge(new Click("i", "acme.shoes", "x", "ip", agent, T0 - 5_000, T0, T0, 1))).isEqualTo(Verdict.BOT_AGENT);
    }

    @Test
    void aDeviceIsBilledThreeTimesAMinuteForOneAdAndStartsAgainWithTheNextMinute() {
        List<Verdict> verdicts = new ArrayList<>();
        for (int i = 0; i < 5; i++) verdicts.add(rules.judge(Clicks.at("a" + i, "acme.shoes", "anna", T0 + i * 1_000)));
        assertThat(verdicts).containsExactly(Verdict.VALID, Verdict.VALID, Verdict.VALID, Verdict.REPEAT_CLICKER, Verdict.REPEAT_CLICKER);
        assertThat(rules.judge(Clicks.at("other", "acme.hats", "anna", T0 + 6_000))).as("another ad has its own count").isEqualTo(Verdict.VALID);
        assertThat(rules.judge(Clicks.at("later", "acme.shoes", "anna", T0 + 60_000))).isEqualTo(Verdict.VALID);
    }

    @Test
    void manyDevicesBehindOneAddressAreCutOffAtTheLimit() {
        int valid = 0;
        for (int i = 0; i < 100; i++) {
            Click c = new Click("n" + i, "acme.shoes", "phone" + i, "one-address", Clicks.PHONE, T0 - 5_000, T0 + i, T0 + i, 1);
            if (rules.judge(c) == Verdict.VALID) valid++;
        }
        assertThat(valid).isEqualTo(60);
    }

    /** What makes recovery exact: a new instance that reads only the last minutes gives the same verdicts as the one that read everything. */
    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5})
    void memoryRebuiltFromTheEndOfTheLogGivesTheSameVerdicts(long seed) {
        List<Click> log = Clicks.mixedLog(seed, 60_000, 0.05);          // about 30 minutes
        int restart = 45_000;
        List<Verdict> withoutCrash = new ArrayList<>(), afterCrash = new ArrayList<>();
        Adjudicator steady = new Adjudicator(Rules.DEFAULT);
        for (Click c : log) withoutCrash.add(steady.judge(c));

        Adjudicator rebuilt = new Adjudicator(Rules.DEFAULT);
        long since = log.get(restart - 1).receivedAt() - Rules.DEFAULT.memoryMs();
        int skipped = 0;
        for (int i = 0; i < log.size(); i++) {
            if (log.get(i).receivedAt() < since) {
                skipped++;
                continue;
            }
            Verdict v = rebuilt.judge(log.get(i));
            if (i >= restart) afterCrash.add(v);
        }
        assertThat(skipped).as("part of the log is really not read again").isGreaterThan(5_000);
        assertThat(afterCrash).isEqualTo(withoutCrash.subList(restart, log.size()));
    }

    @Test
    void aHorizonThatWouldLetATokenBeBilledTwiceIsRefused() {
        Rules shortMemory = new Rules(600_000, 150, 3, 60, 10);
        assertThatThrownBy(() -> shortMemory.checkedFor(30_000)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("10 min");
        assertThat(Rules.DEFAULT.checkedFor(120_000)).isSameAs(Rules.DEFAULT);
    }

    @Test
    void idsAreForgottenAfterTheHorizonSoMemoryIsBounded() {
        SeenClicks seen = new SeenClicks(14);
        for (int minute = 0; minute < 120; minute++) for (int i = 0; i < 100; i++) seen.add(Hash64.of(minute + "/" + i), T0 + minute * 60_000L);
        assertThat(seen.size()).isEqualTo(16 * 100);
    }
}
