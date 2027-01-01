package com.jkbootup.adclicks.collector.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.adclicks.collector.core.ImpressionToken.Signer;
import com.jkbootup.adclicks.collector.core.SplitTable.AdSplit;
import com.jkbootup.adclicks.collector.core.SplitTable.Version;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class TokenAndRoutingTest {
    private static final String OLD = "old-secret-old-secret-old-secret-old", NEW = "new-secret-new-secret-new-secret-new";
    private static final ImpressionToken SHOWN = new ImpressionToken("acme.shoes", "imp-1", 1_769_853_600_000L, 250_000);

    @Test
    void aSignedImpressionComesBackAsItWas() {
        Signer s = new Signer(List.of(NEW));
        assertThat(s.verify(s.sign(SHOWN))).contains(SHOWN);
    }

    @Test
    void anyChangedCharacterMakesTheTokenWorthless() {
        Signer s = new Signer(List.of(NEW));
        String token = s.sign(SHOWN);
        for (int i = 0; i < token.length(); i++) {
            for (char other : "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_=.".toCharArray()) {
                if (other == token.charAt(i)) continue;
                assertThat(s.verify(token.substring(0, i) + other + token.substring(i + 1))).as("changed at %d to %s", i, other).isEmpty();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ".", "abc", "abc.", ".abc", "!!.??", "YWNtZQ.AAAAAAAAAAAAAAAAAAAAAA"})
    void nonsenseIsRefusedWithoutAnError(String token) {
        assertThat(new Signer(List.of(NEW)).verify(token)).isEmpty();
        assertThat(new Signer(List.of(NEW)).verify(null)).isEmpty();
    }

    @Test
    void afterASecretChangedOldLinksStillWorkUntilTheOldSecretIsRemoved() {
        String token = new Signer(List.of(OLD)).sign(SHOWN);
        assertThat(new Signer(List.of(NEW, OLD)).verify(token)).contains(SHOWN);
        assertThat(new Signer(List.of(NEW)).verify(token)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"shoes", "Acme.shoes", "acme.", "acme.shoes|x", "acme/../x.y", "a.b.c"})
    void onlyWellFormedAdIdsCanBeSigned(String ad) {
        assertThatThrownBy(() -> new ImpressionToken(ad, "i", 1, 1)).isInstanceOf(IllegalArgumentException.class);
    }

    /** The aggregator tests the same values. */
    @ParameterizedTest
    @CsvSource({"acme.shoes, 34db32a2a60b15c0, 0", "globex.anvil, 514f115951f21d0e, 6"})
    void theHashIsFixed(String text, String hash, int home) {
        assertThat(Long.toHexString(Hash64.of(text))).isEqualTo(hash);
        assertThat(Routing.home(text, 8)).isEqualTo(home);
    }

    @Test
    void allCopiesOfAClickTakeTheSameWayWhileAnAdIsBeingSplit() {
        SplitTable before = new SplitTable(), after = new SplitTable();
        after.put(new AdSplit("acme.shoes", List.of(new Version(1_000, 4))));
        for (int d = 0; d < 100; d++) {
            String device = "d" + d;
            int early = Routing.partition("acme.shoes", device, before.splits("acme.shoes", 999), 8);
            assertThat(Routing.partition("acme.shoes", device, after.splits("acme.shoes", 999), 8)).isEqualTo(early);
        }
        assertThat(after.splits("acme.shoes", 1_000)).isEqualTo(4);
        assertThat(after.splits("acme.hats", 1_000)).isEqualTo(1);
    }

    @Test
    void aPseudonymDependsOnTheKeyAndDoesNotShowTheAddress() {
        assertThat(new Keyed(NEW).pseudonym("203.0.113.7")).hasSize(16).isEqualTo(new Keyed(NEW).pseudonym("203.0.113.7"))
                .isNotEqualTo(new Keyed(OLD).pseudonym("203.0.113.7")).doesNotContain("203");
    }
}
