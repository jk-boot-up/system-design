package com.jkbootup.objects.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(60)
class CoreTest {
    private static final Instant NOW = Instant.parse("2026-12-31T12:00:00Z");
    private static final String KEY = "demo", SECRET = "a-secret-of-enough-length";

    private static SigV4.Request signed(String method, String path, String query, String hash, Instant at) {
        String stamp = SigV4.stamp(at), auth = SigV4.authorization(method, "localhost:21401", path, query, hash, stamp, KEY, SECRET);
        var headers = Map.of("host", "localhost:21401", "x-amz-date", stamp, "x-amz-content-sha256", hash, "authorization", auth);
        return new SigV4.Request(method, path, query, headers::get);
    }

    private static String secret(String key) { return key.equals(KEY) ? SECRET : null; }

    @Test
    void acceptsItsOwnSignatureWithOddCharacters() {
        var r = signed("PUT", "/bucket/a%20b/%C3%A9+~.txt", "uploads&prefix=x%2Fy", SigV4.UNSIGNED, NOW);
        assertThat(SigV4.verify(r, CoreTest::secret, NOW)).isEqualTo(new SigV4.Verified(KEY, SigV4.UNSIGNED));
    }

    @Test
    void refusesAChangedPathMethodQueryOrHash() {
        var r = signed("GET", "/bucket/mine", "", SigV4.UNSIGNED, NOW);
        for (var bad : new SigV4.Request[] {new SigV4.Request("DELETE", r.path(), "", r.header()), new SigV4.Request("GET", "/bucket/other", "", r.header()), new SigV4.Request("GET", r.path(), "versionId=1", r.header())}) {
            assertThatThrownBy(() -> SigV4.verify(bad, CoreTest::secret, NOW)).isInstanceOf(SigV4.Invalid.class).hasMessageContaining("wrong");
        }
        assertThatThrownBy(() -> SigV4.verify(r, k -> null, NOW)).isInstanceOf(SigV4.Invalid.class);
        assertThatThrownBy(() -> SigV4.verify(new SigV4.Request("GET", "/", "", h -> null), CoreTest::secret, NOW)).hasMessageContaining("not signed");
    }

    @Test
    void refusesAnOldSignature() {
        var r = signed("GET", "/b/k", "", SigV4.UNSIGNED, NOW);
        assertThatThrownBy(() -> SigV4.verify(r, CoreTest::secret, NOW.plusSeconds(901))).hasMessageContaining("clock");
        assertThat(SigV4.verify(r, CoreTest::secret, NOW.plusSeconds(899)).accessKey()).isEqualTo(KEY);
    }

    @Test
    void aLinkWorksUntilItExpiresAndOnlyForItsObject() {
        String link = SigV4.presign("GET", "h", "/b/k", "", KEY, SECRET, NOW, Duration.ofMinutes(5));
        String query = link.substring(link.indexOf('?') + 1);
        assertThat(SigV4.verify(new SigV4.Request("GET", "/b/k", query, h -> h.equals("host") ? "h" : null), CoreTest::secret, NOW.plusSeconds(299)).accessKey()).isEqualTo(KEY);
        assertThatThrownBy(() -> SigV4.verify(new SigV4.Request("GET", "/b/k", query, h -> h.equals("host") ? "h" : null), CoreTest::secret, NOW.plusSeconds(301))).hasMessageContaining("expired");
        assertThatThrownBy(() -> SigV4.verify(new SigV4.Request("GET", "/b/k2", query, h -> h.equals("host") ? "h" : null), CoreTest::secret, NOW)).isInstanceOf(SigV4.Invalid.class);
        String longer = query.replace("X-Amz-Expires=300", "X-Amz-Expires=3000");
        assertThatThrownBy(() -> SigV4.verify(new SigV4.Request("GET", "/b/k", longer, h -> h.equals("host") ? "h" : null), CoreTest::secret, NOW)).hasMessageContaining("wrong");
    }

    @Test
    void theModelAgreesWithTheHandFormulaForNoParityAndForMirrors() {
        assertThat(DurabilityModel.meanYearsToLoss(1, 0, 0.02, 6)).isCloseTo(50, within(1e-9));
        double l = 0.02, mu = 8766 / 6.0;
        assertThat(DurabilityModel.meanYearsToLoss(1, 1, l, 6)).isCloseTo((3 * l + mu) / (2 * l * l), within(1.0));     // the textbook mirror
    }

    /** The closed form against a simulation, at failure rates high enough to see losses. */
    @Test
    void theModelAgreesWithASimulation() {
        Random r = new Random(9);
        double rate = 2.0, hours = 400, mu = 8766 / hours, sum = 0;
        int runs = 20_000;
        for (int i = 0; i < runs; i++) {
            int lost = 0;
            while (lost < 3) {
                double up = (6 - lost) * rate, down = lost * mu;
                sum += -Math.log(1 - r.nextDouble()) / (up + down);
                lost += r.nextDouble() < up / (up + down) ? 1 : -1;
            }
        }
        assertThat(sum / runs).isCloseTo(DurabilityModel.meanYearsToLoss(4, 2, rate, hours), within(0.03 * sum / runs));
    }

    @Test
    void fasterRepairAndMoreParityHelp() {
        double base = DurabilityModel.annualLossProbability(4, 2, 0.02, 6);
        assertThat(DurabilityModel.annualLossProbability(4, 2, 0.02, 1)).isLessThan(base / 30);
        assertThat(DurabilityModel.annualLossProbability(10, 4, 0.02, 6)).isLessThan(base / 100);
        assertThat(DurabilityModel.annualLossProbability(1, 2, 0.02, 6)).isLessThan(base);      // three copies are safer than 4+2, and cost twice the disk
    }

    @Test
    void theBudgetIsNeverExceededAndAlwaysComesBack() throws Exception {
        var budget = new MemoryBudget(1 << 20, Duration.ofSeconds(20));
        AtomicLong used = new AtomicLong(), peak = new AtomicLong();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 300; i++) {
                int size = 64 * 1024 * (1 + i % 7);
                pool.submit(() -> {
                    try (var l = budget.acquire(size)) { peak.accumulateAndGet(used.addAndGet(size), Math::max); Thread.sleep(1); used.addAndGet(-size); }
                    return null;
                });
            }
        }
        assertThat(peak.get()).isLessThanOrEqualTo(1 << 20);
        assertThat(budget.free()).isEqualTo(1 << 20);
    }

    @Test
    void aBusyGatewayRefusesAfterItsPatience() {
        var budget = new MemoryBudget(1 << 20, Duration.ofMillis(20));
        var held = budget.acquire(1 << 20);
        assertThatThrownBy(() -> budget.acquire(1)).isInstanceOf(MemoryBudget.Exhausted.class);
        held.close();
        held.close();                                     // closing twice gives back once
        assertThat(budget.free()).isEqualTo(1 << 20);
    }

    @Test
    void smallDataIsCopiedAndLargeDataIsCut() {
        var layout = new Layout(4, 2, 4 << 20, 128 << 10);
        assertThat(layout.codeFor(10_000).k).isEqualTo(1);
        assertThat(layout.codeFor(128 << 10).k).isEqualTo(1);
        assertThat(layout.codeFor((128 << 10) + 1).k).isEqualTo(4);
        assertThat(Layout.shardLength(10, 4)).isEqualTo(3);
    }

    @org.junit.jupiter.api.Test
    void aLeaseCanBeMadeSmallerAndIsGivenBackOnce() {
        var budget = new MemoryBudget(1 << 20, java.time.Duration.ofMillis(1));
        var lease = budget.acquire(1 << 20);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> budget.acquire(1)).isInstanceOf(MemoryBudget.Exhausted.class);
        lease.shrinkTo(256 << 10);
        org.assertj.core.api.Assertions.assertThat(budget.free()).isEqualTo(768 << 10);
        lease.shrinkTo(512 << 10);                 // never grows again
        org.assertj.core.api.Assertions.assertThat(budget.free()).isEqualTo(768 << 10);
        lease.close();
        lease.close();
        org.assertj.core.api.Assertions.assertThat(budget.free()).isEqualTo(1 << 20);
    }
}
