package com.jkbootup.ids.lease;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.ids.core.IdLayout;
import com.jkbootup.ids.core.IdRefusedException;
import com.jkbootup.ids.core.IdRefusedException.Reason;
import com.jkbootup.ids.core.SnowflakeGenerator;
import com.jkbootup.ids.lease.LeaseKeeper.Outcome;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class LeaseKeeperTest {
    static final long T0 = IdLayout.EPOCH_MS + 31_536_000_000L;

    final AtomicLong storeClock = new AtomicLong(T0);
    final MemoryLeaseStore store = new MemoryLeaseStore(storeClock::get, 1);

    final class Node {
        final AtomicLong clock = new AtomicLong(storeClock.get());
        final SnowflakeGenerator generator = new SnowflakeGenerator(clock::get, 50, 0);
        final LeaseKeeper keeper = new LeaseKeeper(store, generator, clock::get, "node", 60_000);
    }

    void pass(long ms, Node... nodes) {
        storeClock.addAndGet(ms);
        for (Node n : nodes) n.clock.addAndGet(ms);
    }

    static void assertRefused(Reason reason, Node n) {
        assertThatThrownBy(n.generator::next).isInstanceOfSatisfying(IdRefusedException.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }

    @Test
    void renewalsKeepTheSameNumberInUse() {
        Node a = new Node();
        assertThat(a.keeper.tick()).isEqualTo(Outcome.ACQUIRED);
        for (int i = 0; i < 100; i++) {
            pass(10_000, a);
            assertThat(a.keeper.tick()).isEqualTo(Outcome.RENEWED);
            assertThat(IdLayout.parse(a.generator.next()).worker()).isZero();
        }
    }

    @Test
    void theDatabaseMayBeAwayForAsLongAsTheReservedWindow() {
        Node a = new Node();
        a.keeper.tick();
        store.down = true;
        pass(59_999, a);
        assertThatThrownBy(a.keeper::tick).hasMessage("connection refused");
        a.generator.next();
        pass(1, a);
        assertRefused(Reason.WINDOW_ENDED, a);
        store.down = false;
        assertThat(a.keeper.tick()).isEqualTo(Outcome.RENEWED);     // nobody took the number in the meantime
        a.generator.next();
    }

    @Test
    void aFrozenHolderAndItsSuccessorNeverMeet() {
        Node frozen = new Node();
        frozen.keeper.tick();
        long before = frozen.generator.next();
        pass(60_000);                                               // everybody but the frozen node lives on
        Node next = new Node();
        assertThat(next.keeper.tick()).isEqualTo(Outcome.ACQUIRED);
        long successor = next.generator.next();
        long late = frozen.generator.next();                        // it wakes up and has not noticed anything yet
        assertThat(IdLayout.parse(late).worker()).isEqualTo(IdLayout.parse(successor).worker());
        assertThat(late).isGreaterThan(before).isLessThan(successor);
        assertThat(frozen.keeper.tick()).isEqualTo(Outcome.NONE_FREE);
        assertRefused(Reason.NO_WORKER, frozen);
    }

    @Test
    void aStoppedNodeGivesItsNumberBackAtOnce() {
        Node a = new Node();
        a.keeper.tick();
        long last = a.generator.next();
        a.keeper.stop();
        assertRefused(Reason.NO_WORKER, a);
        pass(1);
        Node b = new Node();
        assertThat(b.keeper.tick()).isEqualTo(Outcome.ACQUIRED);
        assertThat(b.generator.next()).isGreaterThan(last);
    }

    @Test
    void aRestartWithAClockThatWentBackCannotRepeatIdentifiers() {
        Node a = new Node();
        a.keeper.tick();
        long last = a.generator.next();
        a.keeper.stop();
        pass(1);
        Node restarted = new Node();
        restarted.clock.addAndGet(-600_000);
        restarted.keeper.tick();
        assertThat(restarted.keeper.clockOffsetMs()).isEqualTo(-600_000);
        assertRefused(Reason.CLOCK_BEHIND, restarted);
        restarted.clock.addAndGet(600_000);
        assertThat(restarted.generator.next()).isGreaterThan(last);
    }

    @Test
    void identifiersOfAProcessGrowEvenWhenItsNumberBecomesSmaller() {
        MemoryLeaseStore two = new MemoryLeaseStore(storeClock::get, 2);
        AtomicLong clock = new AtomicLong(T0);
        SnowflakeGenerator g = new SnowflakeGenerator(clock::get, 50, 0);
        two.acquire("someone", 1);                                  // number 0 is taken for a moment, so the node gets number 1
        LeaseKeeper keeper = new LeaseKeeper(two, g, clock::get, "node", 60_000);
        keeper.tick();
        long before = g.next();
        assertThat(IdLayout.parse(before).worker()).isEqualTo(1);
        two.epoch[1]++;                                             // an operator takes the number away
        storeClock.addAndGet(1);
        assertThat(keeper.tick()).isEqualTo(Outcome.LOST_AND_REPLACED);
        long after = g.next();                                      // same clock reading as before
        assertThat(IdLayout.parse(after).worker()).isZero();
        assertThat(after).isGreaterThan(before);
    }
}
