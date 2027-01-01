package com.jkbootup.editor.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CodecTest {

    @Test
    void anUpdateSurvivesTheRoundTrip() {
        Update u = Update.of(300, new Op.Insert(70_000, new Id(2, 12_345), Side.LEFT, "naïve 語 😀"), new Op.Delete(70_010, List.of(new Op.Range(1, 5, 200), new Op.Range(9, 0, 1))));
        assertThat(Codec.decodeUpdate(Codec.encode(u))).isEqualTo(u);
    }

    @Test
    void oneKeyPressTakesThirteenBytes() {
        // version, site, one operation, right child, counter, parent site, parent counter, length, letter, checksum
        assertThat(Codec.encode(Update.of(3, new Op.Insert(41, new Id(3, 40), Side.RIGHT, "e")))).hasSize(13);
    }

    @ParameterizedTest
    @ValueSource(longs = {31, 32, 33, 34, 35})
    void aSnapshotSurvivesTheRoundTripAndCanBeEditedFurther(long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        LocalEditor ada = new LocalEditor(new Replica(), 1, () -> 0);
        LocalEditor ben = new LocalEditor(new Replica(), 2, () -> 0);
        for (int i = 0; i < 800; i++) {
            Update a = ConvergenceTest.randomEdit(ada, r);
            Update b = ConvergenceTest.randomEdit(ben, r);
            if (a != null) ben.replica().receive(a);
            if (b != null) ada.replica().receive(b);
        }
        Replica back = Codec.decodeReplica(Codec.encode(ada.replica()));
        assertThat(back.text()).isEqualTo(ada.text());
        assertThat(back.versions()).isEqualTo(ada.replica().versions());
        assertThat(back.doc().tombstones()).isEqualTo(ada.replica().doc().tombstones());
        for (int i = 0; i < 200; i++) {
            Update a = ConvergenceTest.randomEdit(ada, r);
            if (a != null) back.receive(a);
        }
        assertThat(back.text()).isEqualTo(ada.text());
    }

    @Test
    void everyFlippedBitIsNoticed() {
        LocalEditor ada = new LocalEditor(new Replica(), 1, () -> 0);
        ada.type(0, "some text that matters");
        ada.erase(4, 5);
        byte[] good = Codec.encode(ada.replica());
        for (int bit = 0; bit < good.length * 8; bit++) {
            byte[] bad = good.clone();
            bad[bit / 8] ^= (byte) (1 << (bit % 8));
            assertThatThrownBy(() -> Codec.decodeReplica(bad)).isInstanceOf(CorruptDataException.class);
        }
    }

    @Test
    void aSnapshotThatWasCutOffIsNoticed() {
        LocalEditor ada = new LocalEditor(new Replica(), 1, () -> 0);
        ada.type(0, "some text");
        byte[] good = Codec.encode(ada.replica());
        for (int n = 0; n < good.length; n++) {
            byte[] bad = java.util.Arrays.copyOf(good, n);
            assertThatThrownBy(() -> Codec.decodeReplica(bad)).isInstanceOf(CorruptDataException.class);
        }
    }
}
