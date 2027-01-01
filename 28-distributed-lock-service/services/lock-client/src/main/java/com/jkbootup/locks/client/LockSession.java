package com.jkbootup.locks.client;

import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * A lease at the lock service, kept alive by a thread in the background.
 *
 * <p>The client must stop believing in its locks before the service gives them away. So the lease is counted from the moment before a renewal was sent, and
 * the service counts from the moment after it arrived; whatever the network does in between, this side ends first. A pause of the whole process
 * can still fall between {@link #isAlive()} and the write that follows it. Only the fencing token helps against that.
 */
public final class LockSession implements AutoCloseable {
    private final LockClient client;
    private final String id = UUID.randomUUID().toString();
    private final String owner;
    private final long leaseMs;
    private final AtomicLong requests = new AtomicLong();
    private final Lease lease;
    private final Thread renewer;
    private volatile boolean closed;

    LockSession(LockClient client, String owner, Duration leaseTime) {
        this.client = client;
        this.owner = owner;
        this.leaseMs = leaseTime.toMillis();
        this.lease = new Lease(leaseMs, () -> System.nanoTime() / 1_000_000);
        long sent = lease.now();
        LockClient.definite(client.call("PUT", "/v1/sessions/" + id, LockClient.object().put("owner", owner).put("ttlMs", leaseMs),
                Duration.ofSeconds(3), Duration.ofSeconds(20)));
        lease.renewed(sent);
        renewer = Thread.ofVirtual().name("renew-" + owner).start(this::renew);
    }

    /** The arithmetic of a lease, apart from threads and network so that it can be tested. */
    static final class Lease {
        private final long length;
        private final LongSupplier clock;
        private volatile long end = Long.MIN_VALUE;
        private volatile boolean lost;

        Lease(long length, LongSupplier clock) {
            this.length = length;
            this.clock = clock;
        }

        long now() {
            return clock.getAsLong();
        }

        synchronized void renewed(long sentAt) {
            end = Math.max(end, sentAt + length);
        }

        void lost() {
            lost = true;
        }

        boolean alive() {
            return !lost && now() < end;
        }

        long leftMs() {
            return lost ? 0 : Math.max(0, end - now());
        }
    }

    private void renew() {
        try {
            while (!closed) {
                Thread.sleep(leaseMs / 3);              // two renewals may fail before the lease is in danger
                if (closed) return;
                long sent = lease.now();
                try {
                    LockClient.Answer a = client.call("POST", "/v1/sessions/" + id + "/keepalive", null, Duration.ofMillis(Math.max(500, leaseMs / 3)),
                            Duration.ofMillis(leaseMs / 2));
                    if (a.status() == 200) {
                        lease.renewed(sent);
                    } else if (a.code().equals("session-gone")) {
                        lease.lost();
                        return;
                    }
                } catch (LockException e) {
                    // no leader for the moment; the lease runs on and the next round tries again
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public String id() {
        return id;
    }

    public String owner() {
        return owner;
    }

    /** False as soon as the locks of this session may belong to somebody else. */
    public boolean isAlive() {
        return !closed && lease.alive();
    }

    public long leaseLeftMs() {
        return lease.leftMs();
    }

    /** Takes the lock or waits for it; empty if it did not become free in time. */
    public Optional<Grant> acquire(String lock, Duration wait) {
        long number = requests.incrementAndGet();
        long deadline = System.nanoTime() + wait.toNanos();
        while (true) {
            long left = Math.max(0, (deadline - System.nanoTime()) / 1_000_000);
            ObjectNode body = LockClient.object().put("session", id).put("request", number).put("waitMs", Math.min(left, 60_000));
            // The same number on every repetition: if the first answer was lost, this one brings the same token.
            LockClient.Answer a = client.call("POST", "/v1/locks/" + lock + "/acquire", body, Duration.ofMillis(Math.min(left, 60_000) + 6_000),
                    Duration.ofMillis(left + 15_000));
            if (a.status() == 200) return Optional.of(new Grant(lock, a.body().path("token").asLong(), a.body().path("waitedMs").asLong()));
            switch (a.code()) {
                case "lock-busy", "wait-timed-out" -> {
                    if (System.nanoTime() >= deadline) return Optional.empty();
                    number = requests.incrementAndGet();
                }
                case "old-request" -> number = requests.incrementAndGet();      // another thread of this session overtook us; nothing has happened
                case "session-gone" -> {
                    lease.lost();
                    throw a.problem();
                }
                default -> throw a.problem();
            }
        }
    }

    public boolean release(Grant grant) {
        ObjectNode body = LockClient.object().put("session", id).put("token", grant.token());
        return LockClient.definite(client.call("POST", "/v1/locks/" + grant.lock() + "/release", body, Duration.ofSeconds(3), Duration.ofSeconds(15)))
                .path("released").asBoolean();
    }

    /** Releases everything at once. If the service cannot be reached, the lease ends by itself. */
    @Override
    public void close() {
        closed = true;
        renewer.interrupt();
        try {
            client.call("DELETE", "/v1/sessions/" + id, null, Duration.ofSeconds(3), Duration.ofSeconds(5));
        } catch (LockException e) {
            // the lease does it
        }
    }
}
