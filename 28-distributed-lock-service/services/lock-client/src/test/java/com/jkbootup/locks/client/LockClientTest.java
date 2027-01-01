package com.jkbootup.locks.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.locks.client.FakeCluster.Say;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

@Timeout(180)
class LockClientTest {
    private static final Say OK = new Say(200, "{}");
    private static final Say TOKEN_7 = new Say(200, "{\"token\":7,\"waitedMs\":3}");

    private static Say problem(int status, String code) {
        return new Say(status, "{\"code\":\"" + code + "\",\"detail\":\"" + code + "\"}");
    }

    @Test
    void theHintOfAFollowerIsFollowed() throws IOException {
        try (FakeCluster f = new FakeCluster(s -> s.node() == 1 ? new Say(421, "{\"code\":\"not-leader\",\"leader\":2}") : TOKEN_7)) {
            LockClient c = new LockClient(f.nodes(), "t");
            for (int i = 0; i < 5; i++) assertEquals(7, c.look("a").path("token").asInt());
            assertTrue(f.seen.stream().filter(s -> s.node() == 1).count() <= 1, "the leader is remembered");
        }
    }

    @Test
    void aLostAnswerIsAskedForAgainWithTheSameNumber() throws IOException {
        AtomicInteger acquires = new AtomicInteger();
        try (FakeCluster f = new FakeCluster(s -> !s.path().endsWith("/acquire") ? OK : acquires.incrementAndGet() < 3 ? null : TOKEN_7)) {
            try (LockSession s = new LockClient(f.nodes(), "t").openSession("me", Duration.ofSeconds(5))) {
                assertEquals(7, s.acquire("a", Duration.ZERO).orElseThrow().token());
            }
            List<String> bodies = f.seen.stream().filter(s -> s.path().endsWith("/acquire")).map(FakeCluster.Seen::body).toList();
            assertEquals(3, bodies.size());
            bodies.forEach(b -> assertTrue(b.contains("\"request\":1,"), b));
        }
    }

    @Test
    void anOvertakenRequestIsRepeatedWithANewNumber() throws IOException {
        try (FakeCluster f = new FakeCluster(s -> !s.path().endsWith("/acquire") ? OK : s.body().contains("\"request\":1,") ? problem(409, "old-request") : TOKEN_7);
             LockSession s = new LockClient(f.nodes(), "t").openSession("me", Duration.ofSeconds(5))) {
            assertEquals(7, s.acquire("a", Duration.ZERO).orElseThrow().token());
        }
    }

    @Test
    void aBusyLockIsNotAnError() throws IOException {
        try (FakeCluster f = new FakeCluster(s -> s.path().endsWith("/acquire") ? problem(409, "lock-busy") : OK);
             LockSession s = new LockClient(f.nodes(), "t").openSession("me", Duration.ofSeconds(5))) {
            assertEquals(Optional.empty(), s.acquire("a", Duration.ZERO));
        }
    }

    @Test
    void aSessionThatIsGoneIsReportedAtOnce() throws IOException {
        try (FakeCluster f = new FakeCluster(s -> s.path().endsWith("/acquire") ? problem(410, "session-gone") : OK);
             LockSession s = new LockClient(f.nodes(), "t").openSession("me", Duration.ofSeconds(5))) {
            assertTrue(s.isAlive());
            assertEquals("session-gone", assertThrows(LockException.class, () -> s.acquire("a", Duration.ZERO)).code());
            assertFalse(s.isAlive());
        }
    }

    @Test
    void renewalsKeepTheLeaseAndTheirFailureEndsIt() throws Exception {
        try (FakeCluster f = new FakeCluster(s -> OK); LockSession s = new LockClient(f.nodes(), "t").openSession("me", Duration.ofMillis(900))) {
            Thread.sleep(1_500);
            assertTrue(s.isAlive(), "renewed several times by now");
            f.script = x -> problem(503, "outcome-unknown");
            Thread.sleep(1_300);
            assertFalse(s.isAlive(), "without a confirmed renewal the client must assume the worst");
        }
    }

    @Test
    void withoutAnyNodeTheClientGivesUpInTime() throws IOException {
        FakeCluster f = new FakeCluster(s -> OK);
        String nodes = f.nodes();
        f.close();
        LockClient c = new LockClient(nodes, "t");
        assertEquals("unavailable", assertThrows(LockException.class,
                () -> c.call("GET", "/v1/locks/a", null, Duration.ofMillis(200), Duration.ofMillis(500))).code());
    }

    @Test
    void theLeaseIsCountedFromTheMomentOfSending() {
        long[] now = {1_000};
        LockSession.Lease lease = new LockSession.Lease(3_000, () -> now[0]);
        assertFalse(lease.alive());
        long sent = lease.now();
        now[0] = 3_500;                                     // the answer took two and a half seconds
        lease.renewed(sent);
        assertEquals(500, lease.leftMs());
        lease.renewed(200);                                 // an answer to an older renewal arrives late and changes nothing
        assertEquals(500, lease.leftMs());
        now[0] = 4_000;
        assertFalse(lease.alive());
    }
}
