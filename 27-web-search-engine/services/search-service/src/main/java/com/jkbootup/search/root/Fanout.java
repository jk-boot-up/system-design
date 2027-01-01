package com.jkbootup.search.root;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Asks one copy of a shard and makes sure that the answer comes in time. A search waits for the slowest of its shards, so a rare delay on one machine becomes
 * a common delay for users: with 100 shards that are slow once in 100 calls, 63 of 100 searches meet a slow one. Three remedies are here:
 *
 * <ul>
 *   <li>choose the copy that has been fast and is not busy;</li>
 *   <li>when the answer takes longer than 95 of 100 usually do, ask another copy as well and use whichever comes first;</li>
 *   <li>at the deadline go on without this shard and say so.</li>
 * </ul>
 *
 * Time and timers are passed in, so that the tests decide what happens when.
 */
final class Fanout {
    interface Timers { Runnable after(long nanos, Runnable task); }     // returns "cancel"

    /** {@code value} is null when no copy answered in time. */
    record Answer<T>(T value, String address, boolean hedged, boolean hedgeWon, int calls) { }

    interface Listener { void hedged(); void hedgeWon(); void failed(); }

    private static final long FIRST_GUESS = 50_000_000, SHORTEST = 3_000_000;

    private final List<List<Replica>> shards;
    private final HedgeBudget budget;
    private final LongSupplier clock;
    private final Timers timers;
    private final Listener listener;
    private final AtomicInteger turn = new AtomicInteger();

    Fanout(List<List<Replica>> shards, double hedgeShare, LongSupplier clock, Timers timers, Listener listener) {
        this.shards = shards; this.budget = new HedgeBudget(hedgeShare); this.clock = clock; this.timers = timers; this.listener = listener;
    }

    int shards() { return shards.size(); }
    List<Replica> replicas(int shard) { return shards.get(shard); }

    /** Never fails: a shard that cannot answer gives an answer without a value. */
    <T> CompletableFuture<Answer<T>> ask(int shard, long deadlineNanos, boolean hedge, Function<Replica, CompletableFuture<T>> send) {
        return new Call<>(shards.get(shard), send).start(deadlineNanos, hedge);
    }

    /**
     * How long to wait before asking a second copy. Taken from the fastest copy of the shard. Taken from all answers together it would fail exactly when it is
     * needed: one slow copy of two pulls the common 95th percentile up to its own delay.
     */
    long hedgeDelay(List<Replica> copies, long deadlineNanos) {
        long best = copies.stream().mapToLong(Replica::p95).filter(v -> v >= 0).min().orElse(FIRST_GUESS);
        return Math.clamp(best, SHORTEST, Math.max(SHORTEST, deadlineNanos / 2));
    }

    private Replica choose(List<Replica> copies, List<Replica> tried) {
        long now = clock.getAsLong();
        int first = Math.floorMod(turn.getAndIncrement(), copies.size());   // equal copies take turns
        Replica best = null, last = null;
        double bestCost = Double.MAX_VALUE;
        for (int i = 0; i < copies.size(); i++) {
            Replica r = copies.get((first + i) % copies.size());
            if (tried.contains(r)) continue;
            if (r.claimTrial(now)) return r;                      // a hedge or a second call covers the user if it is still dead
            if (r.avoid(now)) { last = r; continue; }
            double cost = r.cost(now);
            if (cost < bestCost) { best = r; bestCost = cost; }
        }
        return best != null ? best : last;                       // a copy with a bad record is still better than none
    }

    private final class Call<T> {
        private record Running(Replica replica, long since, boolean hedge) { }

        private final List<Replica> copies, tried = new ArrayList<>();
        private final Function<Replica, CompletableFuture<T>> send;
        private final CompletableFuture<Answer<T>> result = new CompletableFuture<>();
        private final List<Running> running = new ArrayList<>();
        private final List<CompletableFuture<T>> open = new ArrayList<>();
        private boolean hedged;

        Call(List<Replica> copies, Function<Replica, CompletableFuture<T>> send) { this.copies = copies; this.send = send; }

        CompletableFuture<Answer<T>> start(long deadlineNanos, boolean hedge) {
            budget.earn();
            Runnable stopDeadline = timers.after(deadlineNanos, () -> finish(null, null));
            Runnable stopHedge = !hedge || copies.size() < 2 ? () -> { } : timers.after(hedgeDelay(copies, deadlineNanos), this::hedge);
            result.whenComplete((a, e) -> { stopDeadline.run(); stopHedge.run(); });
            call(false);
            return result;
        }

        private void hedge() {
            synchronized (this) {
                if (result.isDone() || tried.size() >= copies.size() || !budget.spend()) return;
                hedged = true;
            }
            listener.hedged();
            call(true);
        }

        private void call(boolean asHedge) {
            Running run;
            CompletableFuture<T> reply;
            synchronized (this) {
                if (result.isDone()) return;
                Replica r = choose(copies, tried);
                if (r == null) return;
                tried.add(r);
                r.begin();
                run = new Running(r, clock.getAsLong(), asHedge);
                running.add(run);
                try { reply = send.apply(r); } catch (RuntimeException e) { reply = CompletableFuture.failedFuture(e); }
                open.add(reply);
            }
            reply.whenComplete((value, error) -> { if (error == null) finish(run, value); else failed(run); });
        }

        private void failed(Running run) {
            boolean again;
            synchronized (this) {
                if (!running.remove(run)) return;                 // cancelled by us, already counted
                run.replica().failed(clock.getAsLong());
                again = running.isEmpty();
            }
            listener.failed();
            if (!again) return;                                   // another copy is still working on it
            if (tried.size() < Math.min(2, copies.size())) call(false); else finish(null, null);
        }

        private void finish(Running winner, T value) {
            List<CompletableFuture<T>> losers;
            Answer<T> answer;
            synchronized (this) {
                if (result.isDone() || winner != null && !running.remove(winner)) return;
                long now = clock.getAsLong();
                if (winner != null) winner.replica().succeeded(now - winner.since(), now);
                // At the deadline silence counts as a failure; next to a faster copy it is only slowness.
                for (Running r : running) if (winner == null) r.replica().timedOut(now - r.since(), now); else r.replica().abandoned(now - r.since(), now);
                running.clear();
                losers = List.copyOf(open);
                answer = new Answer<>(value, winner == null ? null : winner.replica().address, hedged, winner != null && winner.hedge(), tried.size());
            }
            if (answer.hedgeWon()) listener.hedgeWon();
            result.complete(answer);
            losers.forEach(f -> f.cancel(true));                  // frees the connection; the leaf notices its own deadline
        }
    }
}
