package com.jkbootup.leaderboard.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.leaderboard.core.BoardWindow.Kind;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class BoardWindowsTest {
    private static final Instant NEW_YEARS_EVE = Instant.parse("2026-12-31T23:59:59Z");

    private static List<String> ids(Instant t) { return BoardWindows.at(t).stream().map(BoardWindow::id).toList(); }

    @Test
    void oneSecondLaterTheDayHasAnotherNameAndTheWeekHasNot() {
        assertThat(ids(NEW_YEARS_EVE)).containsExactly("daily-2026-12-31", "weekly-2026-W53", "season-12");
        assertThat(ids(NEW_YEARS_EVE.plusSeconds(1))).containsExactly("daily-2027-01-01", "weekly-2026-W53", "season-12");
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void boardsOfOneKindFollowEachOtherWithoutGapOrOverlap(Kind kind) {
        BoardWindow w = BoardWindows.at(kind, Instant.parse("2026-01-05T00:00:00Z"));
        for (int i = 0; i < 400; i++) {
            BoardWindow next = BoardWindows.at(kind, w.end());
            assertThat(next.start()).isEqualTo(w.end());
            assertThat(BoardWindows.at(kind, w.end().minusMillis(1))).isEqualTo(w);
            assertThat(next.id()).isNotEqualTo(w.id());
            w = next;
        }
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void everyBoardFitsIntoTheTimeBitsOfTheKey(Kind kind) {
        BoardWindow w = BoardWindows.at(kind, NEW_YEARS_EVE);
        assertThat(Duration.between(w.start(), w.end()).toSeconds()).isLessThanOrEqualTo(RankKey.MAX_SECONDS);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void anIdLeadsBackToItsBoard(Kind kind) {
        for (int day = 0; day < 800; day++) {
            BoardWindow w = BoardWindows.at(kind, Instant.parse("2026-02-01T12:00:00Z").plus(Duration.ofDays(day)));
            assertThat(BoardWindows.parse(w.id(), Instant.EPOCH)).contains(w);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "hourly", "daily-2026-02-30", "weekly-2027-W53", "weekly-2026-W00", "season-", "season-99999", "daily-2026-12-31x"})
    void namesOfNoBoardAreRefused(String name) {
        assertThat(BoardWindows.parse(name, NEW_YEARS_EVE)).isEmpty();
    }

    @Test
    void aKeyRemembersWhenTheScoreWasReached() {
        BoardWindow day = BoardWindows.at(Kind.DAILY, NEW_YEARS_EVE);
        long key = day.keyFor(840, Instant.parse("2026-12-31T10:15:30.750Z"));
        assertThat(day.reachedAt(key)).isEqualTo(Instant.parse("2026-12-31T10:15:30Z"));
        assertThatThrownBy(() -> day.keyFor(840, day.end())).isInstanceOf(IllegalArgumentException.class);
    }
}
