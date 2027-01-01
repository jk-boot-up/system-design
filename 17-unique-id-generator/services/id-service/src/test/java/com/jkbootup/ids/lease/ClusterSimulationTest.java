package com.jkbootup.ids.lease;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.ids.core.IdLayout;
import com.jkbootup.ids.core.IdRefusedException;
import com.jkbootup.ids.core.SnowflakeGenerator;
import java.util.HashSet;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Five nodes fight for three worker numbers while everything goes wrong at once: clocks jump by up to five minutes in both directions, the clock of the
 * database too; nodes freeze, die and restart; the database goes away, and its answers get lost after the commit.
 *
 * <p>A run is one thread and one seed, so a failure can be repeated exactly.
 */
class ClusterSimulationTest {
    static final int NODES = 5, NUMBERS = 3, STEPS = 40_000;
    static final long LEASE = 60_000;

    record Result(int issued, int duplicates, int refused) {}

    static final class Node {
        long skew;
        long frozenUntil;
        SnowflakeGenerator generator;
        LeaseKeeper keeper;
    }

    /** What people usually mean by a worker lease: the number is mine until I hear otherwise. The window is not enforced on the identifiers. */
    static LeaseStore identityOnly(LeaseStore s) {
        return new LeaseStore() {
            public Optional<Lease> acquire(String o, long ms) {
                return s.acquire(o, ms).map(l -> new Lease(l.worker(), l.epoch(), 0, Long.MAX_VALUE - 1, l.storeNow()));
            }

            public Optional<Renewal> renew(int w, long e, long ms) {
                return s.renew(w, e, ms);
            }

            public void release(int w, long e, long last) {
                s.release(w, e, last);
            }
        };
    }

    static Result run(long seed, boolean reserveTime) {
        Random r = new Random(seed);
        long[] time = {IdLayout.EPOCH_MS + 31_536_000_000L};
        long[] storeSkew = {0};
        MemoryLeaseStore memory = new MemoryLeaseStore(() -> time[0] + storeSkew[0], NUMBERS);
        LeaseStore rules = reserveTime ? memory : identityOnly(memory);
        LeaseStore store = new LeaseStore() {                       // one answer in twenty is lost after the work was done
            private <T> T maybeLost(T answer) {
                if (r.nextInt(20) == 0) throw new IllegalStateException("connection reset");
                return answer;
            }

            public Optional<Lease> acquire(String o, long ms) {
                return maybeLost(rules.acquire(o, ms));
            }

            public Optional<Renewal> renew(int w, long e, long ms) {
                return maybeLost(rules.renew(w, e, ms));
            }

            public void release(int w, long e, long last) {
                rules.release(w, e, last);
                maybeLost(null);
            }
        };
        Node[] nodes = new Node[NODES];
        for (int i = 0; i < NODES; i++) boot(nodes[i] = new Node(), store, time);
        Set<Long> seen = new HashSet<>();
        int issued = 0, duplicates = 0, refused = 0;
        for (int step = 0; step < STEPS; step++) {
            time[0] += r.nextInt(200);
            Node n = nodes[r.nextInt(NODES)];
            int what = r.nextInt(1000);
            if (what < 4) n.skew = r.nextInt(600_001) - 300_000;
            else if (what < 14) n.skew = r.nextInt(21) - 10;
            else if (what < 16) storeSkew[0] = r.nextInt(600_001) - 300_000;
            else if (what < 24) storeSkew[0] = 0;
            else if (what < 28) memory.down = true;
            else if (what < 48) memory.down = false;
            else if (what < 54) n.frozenUntil = time[0] + r.nextInt(180_000);
            else if (what < 58) boot(n, store, time);               // died: nothing was given back
            else if (what < 62) {
                try {
                    n.keeper.stop();
                } catch (IllegalStateException e) {
                    // the database is away or its answer was lost; the process ends anyway
                }
                boot(n, store, time);
            } else if (n.frozenUntil > time[0]) continue;
            else if (what < 200) {
                try {
                    n.keeper.tick();
                } catch (IllegalStateException e) {
                    // the real runner logs this and tries again later
                }
            } else {
                try {
                    for (long id : n.generator.tryNext(1 + r.nextInt(20)).toArray()) {
                        issued++;
                        if (!seen.add(id)) duplicates++;
                    }
                } catch (IdRefusedException e) {
                    refused++;
                }
            }
        }
        return new Result(issued, duplicates, refused);
    }

    static void boot(Node n, LeaseStore store, long[] time) {
        n.generator = new SnowflakeGenerator(() -> time[0] + n.skew, 50, 0);
        n.keeper = new LeaseKeeper(store, n.generator, () -> time[0] + n.skew, "node", LEASE);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 5, 8, 13, 21, 34, 55, 89, 144, 233})
    void noIdentifierIsEverGivenOutTwice(long seed) {
        Result x = run(seed, true);
        assertThat(x.duplicates()).isZero();
        assertThat(x.issued()).isGreaterThan(20_000);               // it did not win by refusing everything
        assertThat(x.refused()).isPositive();
    }

    @Test
    void theSameTroubleBreaksALeaseThatOnlyCoversTheNumber() {
        int broken = 0;
        for (long seed = 1; seed <= 12; seed++) {
            Result x = run(seed, false);
            System.out.println("number-only lease, seed " + seed + ": " + x + "; reserved time: " + run(seed, true));
            if (x.duplicates() > 0) broken++;
        }
        assertThat(broken).isPositive();
    }
}
