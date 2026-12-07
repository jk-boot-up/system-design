package com.jkbootup.kvstore.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class VectorClockTest {
    final VectorClock a1 = VectorClock.EMPTY.increment("a");
    final VectorClock a2 = a1.increment("a");
    final VectorClock a1b1 = a1.increment("b");
    final VectorClock a1c1 = a1.increment("c");

    @Test
    void ordersHistories() {
        assertThat(a1.compare(a2)).isEqualTo(VectorClock.Order.BEFORE);
        assertThat(a2.compare(a1)).isEqualTo(VectorClock.Order.AFTER);
        assertThat(a1.compare(a1)).isEqualTo(VectorClock.Order.EQUAL);
        assertThat(a1b1.compare(a1c1)).isEqualTo(VectorClock.Order.CONCURRENT);
        assertThat(VectorClock.EMPTY.compare(a1)).isEqualTo(VectorClock.Order.BEFORE);
    }

    @Test
    void mergeSeesBothHistories() {
        VectorClock merged = a1b1.merge(a1c1);
        assertThat(merged.encode()).isEqualTo("a:1,b:1,c:1");
        assertThat(a1b1.compare(merged)).isEqualTo(VectorClock.Order.BEFORE);
        assertThat(a1c1.compare(merged)).isEqualTo(VectorClock.Order.BEFORE);
    }

    @Test
    void encodesAndDecodes() {
        assertThat(VectorClock.decode(a1b1.encode())).isEqualTo(a1b1);
        assertThat(VectorClock.decode("")).isEqualTo(VectorClock.EMPTY);
        assertThat(VectorClock.decode(null)).isEqualTo(VectorClock.EMPTY);
        assertThat(VectorClock.decode("node-1:12").counters()).containsEntry("node-1", 12L);
        assertThatThrownBy(() -> VectorClock.decode("garbage")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void reconcileDropsSupersededAndDuplicatesAndKeepsConcurrentSiblings() {
        Versioned old = new Versioned("old", a1, 0, 1);
        Versioned newer = new Versioned("newer", a2, 0, 2);
        Versioned left = new Versioned("left", a1b1, 0, 3);
        Versioned right = new Versioned("right", a1c1, 0, 4);
        assertThat(Versioned.reconcile(List.of(old, newer))).containsExactly(newer);
        assertThat(Versioned.reconcile(List.of(newer, newer))).hasSize(1);
        assertThat(Versioned.reconcile(List.of(left, right, old))).containsExactlyInAnyOrder(left, right);
    }
}
