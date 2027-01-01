package com.jkbootup.leaderboard.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.leaderboard.TestClock;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class TrustTest {
    private final TestClock clock = new TestClock();
    private final SignedTokens tokens = new SignedTokens("0123456789abcdef0123456789abcdef", clock);
    private final ScoreRule rule = new ScoreRule(1000, 500);

    @Test
    void aNoteOpensForItsPurposeUntilItExpires() {
        String note = tokens.issue("run", "some|content", Duration.ofMinutes(30));
        assertThat(tokens.open("run", note)).contains("some|content");
        assertThat(tokens.open("player", note)).isEmpty();
        clock.advance(Duration.ofMinutes(30));
        assertThat(tokens.open("run", note)).isEmpty();
    }

    @Test
    void aChangedOrForgedNoteDoesNotOpen() {
        String note = tokens.issue("player", "mira", Duration.ofMinutes(5));
        String other = new SignedTokens("another-secret-another-secret-another", clock).issue("player", "mira", Duration.ofMinutes(5));
        String body = note.substring(0, note.indexOf('.'));
        assertThat(tokens.open("player", other)).isEmpty();
        assertThat(tokens.open("player", body + "A" + note.substring(note.indexOf('.')))).isEmpty();
        for (String damaged : new String[] {null, "", ".", "abc", "abc.", ".abc", "a.b.c", "ü.ü", body}) assertThat(tokens.open("player", damaged)).isEmpty();
    }

    @Test
    void aShortSecretIsRefusedAtTheStart() {
        assertThatThrownBy(() -> new SignedTokens("short", clock)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nobodyScoresFasterThanTheGameGivesPoints() {
        assertThat(rule.objection(1000, Duration.ZERO)).isEmpty();
        assertThat(rule.objection(1001, Duration.ZERO)).isPresent();
        assertThat(rule.objection(31_000, Duration.ofSeconds(60))).isEmpty();
        assertThat(rule.objection(31_001, Duration.ofSeconds(60))).contains("31001 points in 60000 ms; at most 31000 are possible");
    }

    @Test
    void aClockThatWentBackwardsDoesNotGiveNegativeTime() {
        assertThat(rule.objection(900, Duration.ofSeconds(-5))).isEmpty();
    }
}
