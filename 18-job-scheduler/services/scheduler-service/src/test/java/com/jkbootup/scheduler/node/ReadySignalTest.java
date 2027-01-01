package com.jkbootup.scheduler.node;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ReadySignalTest {
    private final ReadySignal s = new ReadySignal();

    private CompletableFuture<Boolean> waiter(long seen) {
        return CompletableFuture.supplyAsync(() -> { try { return s.await(seen, Duration.ofSeconds(10)); } catch (InterruptedException e) { return false; } });
    }

    @Test
    void aSignalBetweenLookingAndWaitingIsNotLost() throws Exception {
        long seen = s.version();
        s.signal();
        assertThat(s.await(seen, Duration.ZERO)).isTrue();
    }

    @Test
    void givesUpAfterTheLimit() throws Exception { assertThat(s.await(s.version(), Duration.ofMillis(20))).isFalse(); }

    @Test
    void closingLetsEverybodyGo() throws Exception {
        var w = waiter(s.version());
        while (s.waiting() == 0) Thread.sleep(1);
        s.close();
        w.get(2, TimeUnit.SECONDS);
        assertThat(s.waiting()).isZero();
        assertThat(s.closed()).isTrue();
    }
}
