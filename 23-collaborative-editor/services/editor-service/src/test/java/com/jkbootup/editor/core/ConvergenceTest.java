package com.jkbootup.editor.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The promise of the whole design: whoever has the same updates has the same text. */
class ConvergenceTest {

    /** Several people type at random, hear from each other at random times, in a random order and sometimes twice. */
    @ParameterizedTest
    @CsvSource({"2,1", "2,2", "2,3", "3,4", "3,5", "3,6", "5,7", "5,8", "5,9", "8,10", "8,11", "8,12"})
    void replicasConvergeWhateverTheNetworkDoes(int people, long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        long[] now = {0};
        List<LocalEditor> editors = new ArrayList<>();
        List<List<Update>> mail = new ArrayList<>();
        for (int i = 0; i < people; i++) {
            editors.add(new LocalEditor(new Replica(), i + 1, () -> now[0]));
            mail.add(new ArrayList<>());
        }
        for (int round = 0; round < 1_500; round++) {
            now[0] += r.nextInt(1_000);
            int who = r.nextInt(people);
            Update u = randomEdit(editors.get(who), r);
            if (u != null) {
                for (int i = 0; i < people; i++) {
                    if (i == who) continue;
                    mail.get(i).add(u);
                    if (r.nextInt(10) == 0) mail.get(i).add(u);         // the network says it twice
                }
            }
            int reader = r.nextInt(people);
            for (int k = r.nextInt(4); k > 0 && !mail.get(reader).isEmpty(); k--) {
                editors.get(reader).replica().receive(mail.get(reader).remove(r.nextInt(mail.get(reader).size())));
            }
        }
        for (int i = 0; i < people; i++) {
            Collections.shuffle(mail.get(i), new Random(seed + i));
            for (Update u : mail.get(i)) editors.get(i).replica().receive(u);
        }
        String text = editors.getFirst().text();
        for (LocalEditor e : editors) {
            assertThat(e.replica().waiting()).isZero();
            assertThat(e.text()).isEqualTo(text);
            assertThat(e.replica().versions()).isEqualTo(editors.getFirst().replica().versions());
            assertThat(SequenceDocTest.copy(e.replica().doc()).text()).isEqualTo(text);
        }
    }

    static Update randomEdit(LocalEditor e, SplittableRandom r) {
        int length = e.replica().doc().length();
        int dice = r.nextInt(100);
        if (length == 0 || dice < 58) return e.type(r.nextInt(length + 1), Texts.word(r));
        if (dice < 84) {
            int at = r.nextInt(length);
            return e.erase(at, 1 + r.nextInt(Math.min(8, length - at)));
        }
        return dice < 94 ? e.undo() : e.redo();
    }

    @ParameterizedTest
    @ValueSource(longs = {21, 22, 23, 24})
    void whatTheEditorIsToldLeadsToTheSameTextAsReadingTheDocument(long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        LocalEditor writer = new LocalEditor(new Replica(), 1, () -> 0);
        LocalEditor other = new LocalEditor(new Replica(), 2, () -> 0);
        String shown = "";
        for (int i = 0; i < 600; i++) {
            Update u = randomEdit(writer, r);
            if (u != null) for (Change c : other.replica().receive(u)) shown = c.applyTo(shown);
            if (i % 3 == 0) {
                Update back = randomEdit(other, r);
                if (back != null) writer.replica().receive(back);
                shown = other.text();
            }
        }
        assertThat(shown).isEqualTo(other.text()).isEqualTo(writer.text());
    }

    @Test
    void positionsInsteadOfNamesDoNotConverge() {
        // "cat": ada puts an s at the end, position 3, while ben deletes the first letter, position 0
        StringBuilder ada = new StringBuilder("cat").insert(3, "s");
        StringBuilder ben = new StringBuilder("cat").deleteCharAt(0);
        ada.deleteCharAt(0);
        String told = ben.length() >= 3 ? ben.insert(3, "s").toString() : ben + " ← position 3 does not exist here";
        assertThat(ada.toString()).isEqualTo("ats");
        assertThat(told).isNotEqualTo("ats");

        SequenceDoc a = new SequenceDoc();
        a.insert(1, 0, 0, "cat");
        SequenceDoc b = SequenceDocTest.copy(a);
        Op s = a.insert(1, 3, 3, "s");
        Op del = b.delete(2, 0, 0, 1);
        a.apply(2, del);
        b.apply(1, s);
        assertThat(a.text()).isEqualTo("ats").isEqualTo(b.text());
    }

    @Test
    void wordsTypedAtTheSamePlaceDoNotMix() {
        for (boolean backwards : new boolean[] {false, true}) {
            Replica one = new Replica();
            Replica two = new Replica();
            List<Update> fromOne = typeWord(one, 1, "milk", backwards);
            List<Update> fromTwo = typeWord(two, 2, "eggs", backwards);
            fromTwo.forEach(one::receive);
            fromOne.forEach(two::receive);
            assertThat(one.text()).isEqualTo("milkeggs").isEqualTo(two.text());
        }
    }

    @Test
    void theOlderListAlgorithmMixesWordsThatAreTypedBackwards() {
        RgaReference one = new RgaReference();
        RgaReference two = new RgaReference();
        List<RgaReference.Item> a = one.typeBackwards(1, "milk");
        List<RgaReference.Item> b = two.typeBackwards(2, "eggs");
        b.forEach(one::add);
        a.forEach(two::add);
        assertThat(one.text()).isEqualTo(two.text());           // it converges, …
        assertThat(one.text()).isEqualTo("emgiglsk");           // … to something nobody wanted
    }

    private static List<Update> typeWord(Replica r, int site, String word, boolean backwards) {
        List<Update> updates = new ArrayList<>();
        LocalEditor e = new LocalEditor(r, site, () -> 0);
        for (int i = 0; i < word.length(); i++) {
            updates.add(backwards ? e.type(0, word.substring(word.length() - 1 - i, word.length() - i)) : e.type(i, word.substring(i, i + 1)));
        }
        return updates;
    }

    @Test
    void anUpdateThatComesTooEarlyWaits() {
        LocalEditor ada = new LocalEditor(new Replica(), 1, () -> 0);
        Update first = ada.type(0, "ab");
        Update second = ada.erase(0, 1);
        Replica ben = new Replica();
        assertThat(ben.receive(second)).isEmpty();
        assertThat(ben.waiting()).isEqualTo(1);
        assertThat(ben.receive(first)).hasSize(2);
        assertThat(ben.text()).isEqualTo("b");
        assertThat(ben.waiting()).isZero();
    }

    @Test
    void anUpdateSentAgainWithMoreTextOnTheEndAddsOnlyTheNewText() {
        Replica r = new Replica();
        r.receive(Update.of(1, new Op.Insert(0, Id.ROOT, Side.RIGHT, "hel")));
        r.receive(Update.of(1, new Op.Insert(0, Id.ROOT, Side.RIGHT, "hello"), new Op.Delete(5, List.of(new Op.Range(1, 0, 1)))));
        assertThat(r.text()).isEqualTo("ello");
        assertThat(r.next(1)).isEqualTo(6);
    }
}
