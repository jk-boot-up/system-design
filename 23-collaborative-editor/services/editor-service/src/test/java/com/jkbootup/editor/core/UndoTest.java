package com.jkbootup.editor.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UndoTest {
    private long now;
    private LocalEditor ada;
    private LocalEditor ben;

    @BeforeEach
    void twoEditors() {
        ada = new LocalEditor(new Replica(), 1, () -> now);
        ben = new LocalEditor(new Replica(), 2, () -> now);
    }

    private void tell(LocalEditor to, Update u) {
        to.replica().receive(u);
    }

    @Test
    void undoTakesBackMyTypingAndLeavesYours() {
        tell(ben, ada.type(0, "Hello "));
        tell(ada, ben.type(6, "world"));
        tell(ben, ada.undo());
        assertThat(ada.text()).isEqualTo("world").isEqualTo(ben.text());
        tell(ben, ada.redo());
        assertThat(ada.text()).isEqualTo("Hello world").isEqualTo(ben.text());
    }

    @Test
    void lettersTypedWithoutAPauseAreUndoneTogether() {
        ada.type(0, "a");
        now += 100;
        ada.type(1, "b");
        now += 2_000;
        ada.type(2, "c");
        ada.undo();
        assertThat(ada.text()).isEqualTo("ab");
        ada.undo();
        assertThat(ada.text()).isEmpty();
        assertThat(ada.undo()).isNull();
    }

    @Test
    void anOlderEntryFindsTextThatWasDeletedAndBroughtBack() {
        ada.type(0, "abc");
        ada.erase(1, 1);
        ada.undo();                                         // b is back, under a new name
        assertThat(ada.text()).isEqualTo("abc");
        ada.undo();                                         // the typing of "abc" must take the new b away as well
        assertThat(ada.text()).isEmpty();
        ada.redo();
        assertThat(ada.text()).isEqualTo("abc");
        ada.redo();
        assertThat(ada.text()).isEqualTo("ac");
        ada.undo();
        ada.undo();
        assertThat(ada.text()).isEmpty();
    }

    @Test
    void textThatSomebodyElseDeletedIsSkipped() {
        tell(ben, ada.type(0, "one"));
        now += 5_000;
        tell(ben, ada.type(3, " two"));
        tell(ada, ben.erase(3, 4));
        ada.undo();                                         // " two" is gone already, so this undoes "one"
        assertThat(ada.text()).isEmpty();
    }

    @Test
    void twoPeopleWhoUndoTheSameDeletionGetTheTextTwice() {
        // A known price of bringing text back as new text; see the decision record about undo.
        tell(ben, ada.type(0, "word"));
        Update a = ada.erase(0, 4);
        Update b = ben.erase(0, 4);
        tell(ben, a);
        tell(ada, b);
        Update backA = ada.undo();
        Update backB = ben.undo();
        tell(ben, backA);
        tell(ada, backB);
        assertThat(ada.text()).isEqualTo("wordword").isEqualTo(ben.text());
    }

    @Test
    void newTypingForgetsWhatCouldBeRedone() {
        ada.type(0, "a");
        ada.undo();
        ada.type(0, "b");
        assertThat(ada.redo()).isNull();
    }
}
