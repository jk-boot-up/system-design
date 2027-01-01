package com.jkbootup.locks.sim;

import com.jkbootup.locks.core.Reply;
import com.jkbootup.locks.table.Command;
import com.jkbootup.locks.table.Result;
import com.jkbootup.locks.table.Result.Status;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

/**
 * A client that follows the rules of the real client library: it counts its lease from the moment it sent the renewal, repeats unanswered requests
 * with the same number, and stops trusting its locks when the lease is over. Now and then it is frozen. It opens a session, takes locks, holds them for a while, and repeats.
 */
final class SimClient {
    static final int TTL = 2_000;

    private final SimCluster cluster;
    private final String name;
    private final String[] locks;
    private final Map<String, SimClient> believers;         // shared by all clients: who believes to hold which lock
    private final Map<String, Long> highestToken;
    private final Random random;

    private int sessions;
    private String session;
    private long leaseUntil;
    private long request;
    private String wanted;
    private String held;
    private long frozenUntil;
    int granted;
    int lost;

    SimClient(SimCluster cluster, String name, String[] locks, Map<String, SimClient> believers, Map<String, Long> highestToken) {
        this.cluster = cluster;
        this.name = name;
        this.locks = locks;
        this.believers = believers;
        this.highestToken = highestToken;
        this.random = new Random(cluster.random.nextLong());
    }

    void start() {
        later(random.nextInt(200), this::open);
    }

    boolean believesToHold() {
        return held != null && cluster.now < leaseUntil;
    }

    /** The process stands still, as in a long garbage collection or a suspended machine: its timers and answers wait, its lease does not. */
    void freeze(long ms) {
        frozenUntil = cluster.now + ms;
    }

    private void later(long delay, Runnable action) {
        cluster.after(delay, () -> {
            if (cluster.now < frozenUntil) later(frozenUntil - cluster.now, action);
            else action.run();
        });
    }

    /** Sends to a random node, follows the hint to the leader, and gives up after a while like a real HTTP client. */
    private void call(java.util.function.BiConsumer<SimCluster.Node, Consumer<Reply>> request, long timeout, Consumer<Reply> done) {
        int target = cluster.leader() != null && random.nextInt(10) > 0 ? cluster.leader().id : 1 + random.nextInt(cluster.nodes.size());
        long there = 1 + random.nextInt(5);
        long back = 1 + random.nextInt(5);
        boolean[] answered = {false};
        cluster.after(there, () -> {
            SimCluster.Node n = cluster.nodes.get(target);
            n.run(() -> request.accept(n, reply -> cluster.after(back, () -> {
                if (answered[0] || random.nextDouble() < cluster.loss) return;
                answered[0] = true;
                later(0, () -> done.accept(reply));
            })));
        });
        later(timeout, () -> {
            if (answered[0]) return;
            answered[0] = true;
            done.accept(new Reply.Unknown());
        });
    }

    private void open() {
        session = name + "-" + ++sessions;
        request = 0;
        long sent = cluster.now;
        openAgain(session, sent);
    }

    private void openAgain(String s, long sent) {
        call((n, cb) -> n.server.submit(cluster.now, new Command.OpenSession(s, "sim", name, TTL), cb), 500, reply -> {
            if (reply instanceof Reply.Done) {
                leaseUntil = sent + TTL;
                later(TTL / 4, () -> renew(s));
                next();
            } else {
                later(50, () -> openAgain(s, sent));
            }
        });
    }

    private void renew(String s) {
        if (!s.equals(session)) return;
        long sent = cluster.now;
        call((n, cb) -> n.server.keepAlive(cluster.now, s, "sim", cb), 300, reply -> {
            if (!s.equals(session)) return;
            if (reply instanceof Reply.Done(Result r)) {
                if (r.status() == Status.NO_SESSION) {
                    over();
                    return;
                }
                leaseUntil = Math.max(leaseUntil, sent + TTL);
                later(TTL / 4, () -> renew(s));
            } else {
                later(30, () -> renew(s));
            }
        });
    }

    private void over() {
        lost++;
        drop();
        session = null;
        wanted = null;
        later(50, this::open);
    }

    private void drop() {
        if (held != null) believers.remove(held, this);
        held = null;
    }

    private void next() {
        wanted = locks[random.nextInt(locks.length)];
        take(session, wanted, ++request, 200 + random.nextInt(1500));
    }

    private void take(String s, String lock, long number, long wait) {
        if (!s.equals(session)) return;
        call((n, cb) -> n.server.acquire(cluster.now, s, "sim", number, lock, wait, cb), wait + 500, reply -> {
            if (!s.equals(session)) return;
            if (!(reply instanceof Reply.Done(Result r))) {
                later(40, () -> take(s, lock, number, wait));
                return;
            }
            switch (r.status()) {
                case GRANTED -> hold(s, lock, r.token());
                case NO_SESSION -> over();
                default -> later(20, () -> {
                    if (s.equals(session)) next();
                });
            }
        });
    }

    private void hold(String s, String lock, long token) {
        if (cluster.now >= leaseUntil) {        // too late to be of use; the session will be gone soon
            later(20, () -> letGo(s, lock, token));
            return;
        }
        SimClient other = believers.put(lock, this);
        if (other != null && other != this && other.believesToHold()) {
            throw new AssertionError("at " + cluster.now + " both " + other.name + " and " + name + " believe to hold " + lock);
        }
        long highest = highestToken.getOrDefault(lock, 0L);
        if (token <= highest) throw new AssertionError(lock + " was granted with token " + token + " after " + highest);
        highestToken.put(lock, token);
        granted++;
        held = lock;
        later(20 + random.nextInt(600), () -> {
            if (s.equals(session)) letGo(s, lock, token);
        });
    }

    private void letGo(String s, String lock, long token) {
        if (!s.equals(session)) return;
        drop();                                 // stop using it first, tell the service second
        call((n, cb) -> n.server.submit(cluster.now, new Command.Release(s, "sim", lock, token), cb), 500, reply -> {
            if (!s.equals(session)) return;
            if (reply instanceof Reply.Done) later(random.nextInt(100), () -> {
                if (s.equals(session)) next();
            });
            else later(40, () -> letGo(s, lock, token));
        });
    }

    static Map<String, SimClient> newBelievers() {
        return new HashMap<>();
    }
}
