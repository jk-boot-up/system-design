package com.jkbootup.ids.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class UuidV7GeneratorTest {
    final AtomicLong now = new AtomicLong(1_798_711_200_000L);
    final UuidV7Generator g = new UuidV7Generator(now::get, new Random(17));

    @Test
    void versionVariantAndTimeAreInTheirPlaces() {
        for (UUID id : g.next(1000)) {
            assertThat(id.version()).isEqualTo(7);
            assertThat(id.variant()).isEqualTo(2);
            assertThat(UuidV7Generator.millisOf(id)).isEqualTo(now.get());
        }
    }

    @Test
    void textOrderIsTheOrderOfCreationAlsoInsideAMillisecond() {
        String[] ids = Arrays.stream(g.next(10_000)).map(UUID::toString).toArray(String[]::new);
        String[] sorted = ids.clone();
        Arrays.sort(sorted);
        assertThat(ids).isEqualTo(sorted);
    }

    @Test
    void theCounterHasAtLeastHalfItsRoomLeftWhenAMillisecondBegins() {
        for (int i = 0; i < 1000; i++) {
            now.incrementAndGet();
            assertThat(g.next().getMostSignificantBits() & 0xFFF).isLessThan(2048);
        }
    }

    @Test
    void aFullCounterCarriesIntoTheTime() {
        UUID[] ids = g.next(5000);
        assertThat(UuidV7Generator.millisOf(ids[4999])).isBetween(now.get() + 1, now.get() + 2);
        assertThat(ids[4999].version()).isEqualTo(7);
    }

    @Test
    void aStepBackOfAnHourKeepsTheOrder() {
        String before = g.next().toString();
        now.addAndGet(-3_600_000);
        assertThat(g.next().toString()).isGreaterThan(before);
    }

    @Test
    void twoProcessesInTheSameMillisecondDoNotCollide() {
        Set<UUID> seen = new HashSet<>();
        for (int node = 0; node < 50; node++) seen.addAll(Arrays.asList(new UuidV7Generator(now::get, new Random(node)).next(2000)));
        assertThat(seen).hasSize(100_000);
    }

    @Test
    void theTimeOfAnotherVersionIsNotGuessed() {
        assertThatIllegalArgumentException().isThrownBy(() -> UuidV7Generator.millisOf(UUID.randomUUID()));
    }
}
