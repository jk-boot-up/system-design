package com.jkbootup.leaderboard.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

class RankKeyTest {
    @Test
    void aHigherScoreWinsWhateverTheTime() {
        assertThat(RankKey.encode(501, RankKey.MAX_SECONDS)).isGreaterThan(RankKey.encode(500, 0));
    }

    @Test
    void ofEqualScoresTheEarlierOneWins() {
        assertThat(RankKey.encode(500, 10)).isGreaterThan(RankKey.encode(500, 11));
    }

    @Test
    void theLargestKeyIsTheLargestNumberADoubleCanCountTo() {
        long largest = RankKey.encode(RankKey.MAX_SCORE, 0);
        assertThat(largest).isEqualTo((1L << 53) - 1);
        assertThat((long) (double) largest).isEqualTo(largest);
        assertThat((double) largest).isNotEqualTo((double) (largest - 1));
    }

    @Test
    void everyKeySurvivesTheTripThroughADouble() {
        SplittableRandom random = new SplittableRandom(7);
        for (int i = 0; i < 100_000; i++) {
            long score = random.nextLong(RankKey.MAX_SCORE + 1), second = random.nextLong(RankKey.MAX_SECONDS + 1);
            long key = (long) (double) RankKey.encode(score, second);
            assertThat(RankKey.score(key)).isEqualTo(score);
            assertThat(RankKey.secondsIntoBoard(key)).isEqualTo(second);
        }
    }

    @Test
    void valuesThatDoNotFitAreRefusedAndNotCutOff() {
        assertThatThrownBy(() -> RankKey.encode(RankKey.MAX_SCORE + 1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RankKey.encode(-1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RankKey.encode(1, RankKey.MAX_SECONDS + 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
