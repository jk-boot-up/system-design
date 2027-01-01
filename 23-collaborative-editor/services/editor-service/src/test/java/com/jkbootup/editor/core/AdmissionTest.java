package com.jkbootup.editor.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.editor.core.Admission.Decision;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AdmissionTest {
    private final Replica replica = new Replica();
    private Admission admission;

    @BeforeEach
    void aDocumentWithSomeText() {
        replica.receive(Update.of(1, new Op.Insert(0, Id.ROOT, Side.RIGHT, "hello")));
        admission = new Admission(replica, new Admission.Limits(3, 20, 30, 100));
    }

    private static String code(Decision d) {
        return d instanceof Decision.Reject(var code, var detail) ? code : d.getClass().getSimpleName();
    }

    @Test
    void newTypingIsAccepted() {
        Update u = Update.of(2, new Op.Insert(0, new Id(1, 4), Side.RIGHT, " world"));
        assertThat(admission.consider(u)).isEqualTo(new Decision.Accept(u));
        assertThat(replica.text()).isEqualTo("hello");      // deciding changes nothing
    }

    @Test
    void theSameUpdateAgainIsADuplicateInTheDocumentAndInTheBatch() {
        assertThat(admission.consider(Update.of(1, new Op.Insert(0, Id.ROOT, Side.RIGHT, "hello")))).isEqualTo(new Decision.Duplicate(5));
        Update u = Update.of(2, new Op.Insert(0, new Id(1, 4), Side.RIGHT, "!"));
        admission.consider(u);
        assertThat(admission.consider(u)).isEqualTo(new Decision.Duplicate(1));
    }

    @Test
    void onlyTheUnknownPartOfARepeatedUpdateIsAccepted() {
        Decision d = admission.consider(Update.of(1, new Op.Insert(0, Id.ROOT, Side.RIGHT, "hello you")));
        assertThat(d).isEqualTo(new Decision.Accept(Update.of(1, new Op.Insert(5, new Id(1, 4), Side.RIGHT, " you"))));
    }

    @Test
    void aGapIsRejected() {
        assertThat(code(admission.consider(Update.of(1, new Op.Insert(7, new Id(1, 4), Side.RIGHT, "x"))))).isEqualTo("counter-gap");
    }

    @Test
    void aLaterUpdateMayBuildOnAnEarlierOneOfTheSameBatch() {
        assertThat(code(admission.consider(Update.of(2, new Op.Insert(0, new Id(1, 4), Side.RIGHT, "abc"))))).isEqualTo("Accept");
        assertThat(code(admission.consider(Update.of(2, new Op.Delete(3, List.of(new Op.Range(2, 1, 2))))))).isEqualTo("Accept");
        assertThat(code(admission.consider(Update.of(3, new Op.Insert(0, new Id(2, 2), Side.RIGHT, "x"))))).isEqualTo("Accept");
    }

    @Test
    void charactersThatDoNotExistAreRejected() {
        assertThat(code(admission.consider(Update.of(2, new Op.Insert(0, new Id(1, 5), Side.RIGHT, "x"))))).isEqualTo("unknown-character");
        assertThat(code(admission.consider(Update.of(2, new Op.Delete(0, List.of(new Op.Range(1, 3, 3))))))).isEqualTo("unknown-character");
        assertThat(code(admission.consider(Update.of(2, new Op.Delete(0, List.of(new Op.Range(0, 0, 1))))))).isEqualTo("unknown-character");
        assertThat(code(admission.consider(Update.of(2, new Op.Insert(0, Id.ROOT, Side.LEFT, "x"))))).isEqualTo("unknown-character");
    }

    @Test
    void sizesHaveLimits() {
        assertThat(code(admission.consider(Update.of(2, new Op.Insert(0, new Id(1, 4), Side.RIGHT, "x".repeat(21)))))).isEqualTo("update-too-large");
        admission.consider(Update.of(2, new Op.Insert(0, new Id(1, 4), Side.RIGHT, "x".repeat(20))));
        assertThat(code(admission.consider(Update.of(2, new Op.Insert(20, new Id(1, 4), Side.RIGHT, "x".repeat(6)))))).isEqualTo("document-too-large");
        assertThat(code(admission.consider(Update.of(2, new Op.Delete(20, List.of(new Op.Range(2, 0, 20))))))).isEqualTo("Accept");      // deleting always works
    }

    @Test
    void halfACharacterPairIsRejected() {
        String smile = "😀";
        assertThat(code(admission.consider(Update.of(2, new Op.Insert(0, new Id(1, 4), Side.RIGHT, smile))))).isEqualTo("Accept");
        assertThat(code(admission.consider(Update.of(3, new Op.Insert(0, new Id(1, 4), Side.RIGHT, smile.substring(0, 1)))))).isEqualTo("malformed-text");
        assertThat(code(admission.consider(Update.of(3, new Op.Insert(0, new Id(1, 4), Side.RIGHT, smile.substring(1)))))).isEqualTo("malformed-text");
    }
}
