package com.jkbootup.editor.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SequenceDocTest {

    @Test
    void oneWordTypedLetterByLetterIsOneBlock() {
        SequenceDoc doc = new SequenceDoc();
        String word = "collaboration";
        for (int i = 0; i < word.length(); i++) doc.insert(1, i, i, word.substring(i, i + 1));
        assertThat(doc.text()).isEqualTo(word);
        assertThat(doc.blockCount()).isEqualTo(1);
    }

    @Test
    void typingInTheMiddleHangsTheNewTextOnTheLetterAfterIt() {
        SequenceDoc doc = new SequenceDoc();
        doc.insert(1, 0, 0, "held");
        Op.Insert op = doc.insert(1, 4, 3, "lo worl");
        assertThat(op).isEqualTo(new Op.Insert(4, new Id(1, 3), Side.LEFT, "lo worl"));
        assertThat(doc.text()).isEqualTo("hello world");
        assertThat(doc.blockCount()).isEqualTo(3);
    }

    @Test
    void deletingKeepsThePlaceButNotTheText() {
        SequenceDoc doc = new SequenceDoc();
        doc.insert(1, 0, 0, "abcdef");
        doc.delete(1, 6, 1, 3);
        assertThat(doc.text()).isEqualTo("aef");
        assertThat(doc.tombstones()).isEqualTo(3);
        List<BlockRecord> blocks = new ArrayList<>();
        doc.forEachBlock(blocks::add);
        assertThat(blocks).extracting(BlockRecord::text).containsExactly("a", null, "ef");
    }

    @Test
    void neighbouringTombstonesOfOneRunBecomeOneBlock() {
        SequenceDoc doc = new SequenceDoc();
        doc.insert(1, 0, 0, "0123456789");
        int counter = 10;
        for (int i = 0; i < 8; i++) doc.delete(1, counter++, 1, 1);       // eight times the delete key
        assertThat(doc.text()).isEqualTo("09");
        assertThat(doc.blockCount()).isEqualTo(3);
        assertThat(doc.tombstones()).isEqualTo(8);
    }

    @Test
    void backspaceOverAWordAlsoLeavesOneTombstone() {
        SequenceDoc doc = new SequenceDoc();
        doc.insert(1, 0, 0, "keep remove");
        int counter = 11;
        for (int i = 10; i >= 4; i--) doc.delete(1, counter++, i, 1);
        assertThat(doc.text()).isEqualTo("keep");
        assertThat(doc.blockCount()).isEqualTo(2);
    }

    @Test
    void deletingTwiceIsDeletingOnce() {
        SequenceDoc doc = new SequenceDoc();
        doc.insert(1, 0, 0, "abc");
        Op.Delete op = new Op.Delete(3, List.of(new Op.Range(1, 1, 1)));
        assertThat(doc.apply(1, op)).containsExactly(new Change(1, 1, ""));
        assertThat(doc.apply(2, op)).isEmpty();
        assertThat(doc.text()).isEqualTo("ac");
    }

    @Test
    void textCanBeInsertedInsideATombstone() {
        SequenceDoc a = new SequenceDoc();
        a.insert(1, 0, 0, "abcdef");
        SequenceDoc b = copy(a);
        Op delete = a.delete(1, 6, 1, 4);           // a deletes "bcde" while …
        Op insert = b.insert(2, 0, 3, "XY");        // … b types into the middle of it
        a.apply(2, insert);
        b.apply(1, delete);
        assertThat(a.text()).isEqualTo("aXYf").isEqualTo(b.text());
    }

    @Test
    void aCursorStaysWithItsLetter() {
        SequenceDoc doc = new SequenceDoc();
        doc.insert(1, 0, 0, "one two");
        Id afterOne = doc.idAt(2);
        doc.insert(2, 0, 0, ">> ");
        assertThat(doc.indexAfter(afterOne)).isEqualTo(6);
        doc.delete(2, 3, 3, 4);                     // the letter itself goes away: the cursor stays where it was
        assertThat(doc.text()).isEqualTo(">> two");
        assertThat(doc.indexAfter(afterOne)).isEqualTo(3);
        assertThat(doc.indexAfter(Id.ROOT)).isZero();
    }

    @Test
    void positionsOutsideTheTextAreRefused() {
        SequenceDoc doc = new SequenceDoc();
        doc.insert(1, 0, 0, "abc");
        assertThatThrownBy(() -> doc.insert(1, 3, 4, "x")).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> doc.delete(1, 3, 2, 2)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> doc.apply(2, new Op.Insert(0, new Id(9, 9), Side.RIGHT, "x"))).isInstanceOf(MissingDependencyException.class);
    }

    /** The balanced tree, the splitting and the joining against the simplest thing that can be right: a string. */
    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8})
    void randomEditsGiveTheSameTextAsAPlainString(long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        SequenceDoc doc = new SequenceDoc();
        StringBuilder plain = new StringBuilder();
        int[] next = new int[4];
        for (int i = 0; i < 3_000; i++) {
            int site = 1 + r.nextInt(3);
            if (plain.isEmpty() || r.nextInt(100) < 60) {
                int at = r.nextInt(plain.length() + 1);
                String text = Texts.word(r);
                doc.insert(site, next[site], at, text);
                next[site] += text.length();
                plain.insert(at, text);
            } else {
                int at = r.nextInt(plain.length());
                int n = 1 + r.nextInt(Math.min(12, plain.length() - at));
                doc.delete(site, next[site]++, at, n);
                plain.delete(at, at + n);
            }
            if (i % 200 == 0) {
                assertThat(doc.text()).isEqualTo(plain.toString());
                for (int k = 0; k < plain.length(); k += 7) assertThat(doc.indexAfter(doc.idAt(k))).isEqualTo(k + 1);
            }
        }
        assertThat(doc.text()).isEqualTo(plain.toString());
        assertThat(copy(doc).text()).isEqualTo(plain.toString());
    }

    static SequenceDoc copy(SequenceDoc doc) {
        List<BlockRecord> blocks = new ArrayList<>();
        doc.forEachBlock(blocks::add);
        return SequenceDoc.fromBlocks(blocks);
    }
}
