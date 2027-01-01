package com.jkbootup.ids.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Instant;
import java.util.Random;
import org.junit.jupiter.api.Test;

class IdLayoutTest {
    @Test
    void everyPartComesBackFromTheIdentifier() {
        Random r = new Random(17);
        for (int i = 0; i < 100_000; i++) {
            long ms = r.nextLong(IdLayout.MAX_TIME + 1);
            int worker = r.nextInt(IdLayout.WORKERS), sequence = r.nextInt(IdLayout.SEQUENCES);
            IdLayout.Parts p = IdLayout.parse(IdLayout.compose(IdLayout.tick(ms, sequence), worker));
            assertThat(p).isEqualTo(new IdLayout.Parts(Instant.ofEpochMilli(IdLayout.EPOCH_MS + ms), worker, sequence));
        }
    }

    @Test
    void aLaterMillisecondIsAlwaysALargerNumberWhateverTheWorker() {
        Random r = new Random(17);
        for (int i = 0; i < 100_000; i++) {
            long ms = r.nextLong(IdLayout.MAX_TIME);
            long early = IdLayout.compose(IdLayout.tick(ms, IdLayout.SEQUENCES - 1), IdLayout.WORKERS - 1);
            long late = IdLayout.compose(IdLayout.tick(ms + 1, 0), 0);
            assertThat(late).isGreaterThan(early).isPositive();
        }
    }

    @Test
    void theLastPossibleIdentifierUsesAll63Bits() {
        assertThat(IdLayout.compose(IdLayout.tick(IdLayout.MAX_TIME, IdLayout.SEQUENCES - 1), IdLayout.WORKERS - 1)).isEqualTo(Long.MAX_VALUE);
        assertThat(IdLayout.parse(Long.MAX_VALUE).time()).isEqualTo(Instant.parse("2095-09-07T15:47:35.551Z"));
    }

    @Test
    void valuesOutsideTheirBitsAreRefusedAndNeverCutOff() {
        assertThatIllegalArgumentException().isThrownBy(() -> IdLayout.compose(0, IdLayout.WORKERS));
        assertThatIllegalArgumentException().isThrownBy(() -> IdLayout.compose(0, -1));
        assertThatIllegalArgumentException().isThrownBy(() -> IdLayout.compose(IdLayout.tick(IdLayout.MAX_TIME + 1, 0), 0));
        assertThatIllegalArgumentException().isThrownBy(() -> IdLayout.parse(-1));
    }

    @Test
    void aTimeBoundarySplitsIdentifiersIntoBeforeAndFrom() {
        Instant ten = Instant.parse("2026-12-31T10:00:00Z");
        long boundary = IdLayout.lowestAt(ten);
        long ms = ten.toEpochMilli() - IdLayout.EPOCH_MS;
        assertThat(IdLayout.compose(IdLayout.tick(ms - 1, 4095), 1023)).isLessThan(boundary);
        assertThat(IdLayout.compose(IdLayout.tick(ms, 0), 0)).isEqualTo(boundary);
        assertThatIllegalArgumentException().isThrownBy(() -> IdLayout.lowestAt(Instant.parse("2025-12-31T23:59:59Z")));
    }
}
