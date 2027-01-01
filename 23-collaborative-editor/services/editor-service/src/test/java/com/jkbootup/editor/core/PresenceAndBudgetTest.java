package com.jkbootup.editor.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.editor.core.PresenceBoard.Presence;
import org.junit.jupiter.api.Test;

class PresenceAndBudgetTest {
    private static Presence at(String id, int counter) {
        return new Presence(id, "ada", new Id(1, counter), new Id(1, counter));
    }

    @Test
    void onlyTheLastPlaceOfACursorIsTold() {
        PresenceBoard board = new PresenceBoard(30_000);
        for (int i = 0; i < 50; i++) board.put(at("a", i), true, i);
        assertThat(board.drain().changed()).containsExactly(at("a", 49));
        assertThat(board.drain().isEmpty()).isTrue();
        board.put(at("a", 49), true, 60);                       // a renewal is no news
        assertThat(board.drain().isEmpty()).isTrue();
    }

    @Test
    void cursorsOfASilentServerDisappearAndOurOwnStay() {
        PresenceBoard board = new PresenceBoard(30_000);
        board.put(at("here-1", 1), true, 0);
        board.put(at("there-1", 2), false, 0);
        board.put(at("there-2", 3), false, 20_000);
        board.drain();
        board.expire(30_001);
        assertThat(board.drain().gone()).containsExactly("there-1");
        assertThat(board.all()).extracting(Presence::id).containsExactly("here-1", "there-2");
    }

    @Test
    void whoLeavesBeforeBeingAnnouncedIsNotAnnounced() {
        PresenceBoard board = new PresenceBoard(30_000);
        board.put(at("a", 1), true, 0);
        board.remove("a");
        board.remove("never-seen");
        PresenceBoard.Delta d = board.drain();
        assertThat(d.changed()).isEmpty();
        assertThat(d.gone()).containsExactly("a");
    }

    @Test
    void aBudgetAllowsABurstAndThenASteadyRate() {
        MessageBudget budget = new MessageBudget(10, 5, 0);
        for (int i = 0; i < 5; i++) assertThat(budget.take(0)).isTrue();
        assertThat(budget.take(0)).isFalse();
        assertThat(budget.take(100)).isTrue();
        assertThat(budget.take(150)).isFalse();
        assertThat(budget.take(100_000)).isTrue();
    }
}
