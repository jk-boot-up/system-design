package com.jkbootup.search.root;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.search.core.query.Hit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** Time stands still here and moves only when a test says so: no sleeping, no luck. */
class FanoutTest {
    private static final long MS = 1_000_000;

    private long now;
    private final List<Object[]> timers = new ArrayList<>();
    private final Map<String, CompletableFuture<String>> open = new HashMap<>();
    private final List<String> sent = new ArrayList<>();
    private int hedges, won;

    private final Fanout.Timers clockwork = (nanos, task) -> { Object[] t = {now + nanos, task}; timers.add(t); return () -> timers.remove(t); };

    private Fanout fanout(double share, String... copies) {
        return new Fanout(List.of(java.util.Arrays.stream(copies).map(Replica::new).toList()), share, () -> now, clockwork,
                new Fanout.Listener() { public void hedged() { hedges++; } public void hedgeWon() { won++; } public void failed() { } });
    }

    private void pass(long ms) {
        long end = now + ms * MS;
        while (true) {
            Object[] next = timers.stream().min(Comparator.comparingLong(t -> (long) t[0])).filter(t -> (long) t[0] <= end).orElse(null);
            if (next == null) break;
            now = (long) next[0];
            timers.remove(next);
            ((Runnable) next[1]).run();
        }
        now = end;
    }

    private CompletableFuture<String> send(Replica r) { sent.add(r.address); CompletableFuture<String> f = new CompletableFuture<>(); open.put(r.address, f); return f; }

    private CompletableFuture<Fanout.Answer<String>> ask(Fanout f, boolean hedge) { return f.ask(0, 400 * MS, hedge, this::send); }

    /** Lets every copy answer in the given time until enough answers are known. */
    private void warmUp(Fanout f, long ms) {
        for (int i = 0; i < 60; i++) { var a = ask(f, false); String to = sent.getLast(); pass(ms); open.get(to).complete("ok"); assertThat(a).isCompleted(); }
        sent.clear();
    }

    @Test void aQuickAnswerCostsOneCall() {
        Fanout f = fanout(0.1, "a", "b");
        warmUp(f, 5);
        var a = ask(f, true);
        pass(2);
        open.get(sent.getFirst()).complete("answer");
        assertThat(a.join().value()).isEqualTo("answer");
        assertThat(sent).hasSize(1);
        assertThat(timers).isEmpty();
    }

    @Test void aSlowCopyIsOvertakenByAnotherOne() {
        Fanout f = fanout(0.1, "a", "b");
        warmUp(f, 5);
        var a = ask(f, true);
        String slow = sent.getFirst();
        pass(4);
        assertThat(sent).hasSize(1);
        pass(2);
        assertThat(sent).hasSize(2).doesNotHaveDuplicates();
        open.get(sent.get(1)).complete("from the other");
        assertThat(a.join()).satisfies(r -> { assertThat(r.value()).isEqualTo("from the other"); assertThat(r.hedgeWon()).isTrue(); });
        assertThat(open.get(slow)).isCancelled();
        assertThat(won).isEqualTo(1);
    }

    @Test void theExtraCallsStayWithinTheirShare() {
        Fanout f = fanout(0.1, "a", "b");
        warmUp(f, 5);
        for (int i = 0; i < 200; i++) { sent.clear(); ask(f, true); pass(100); List.copyOf(sent).forEach(s -> open.get(s).complete("late")); }
        assertThat(hedges).isBetween(20, 31);                     // 10 saved up, and 1 in 10 of 200
    }

    @Test void aFailedCopyIsReplacedAtOnce() {
        Fanout f = fanout(0.1, "a", "b");
        var a = ask(f, true);
        open.get(sent.getFirst()).completeExceptionally(new java.io.IOException("refused"));
        assertThat(sent).hasSize(2);
        open.get(sent.get(1)).complete("ok");
        assertThat(a.join().value()).isEqualTo("ok");
        assertThat(hedges).isZero();
    }

    @Test void whenAllCopiesFailTheAnswerIsMissingNotLate() {
        Fanout f = fanout(0.1, "a", "b");
        var a = ask(f, true);
        for (int i = 0; i < 2; i++) open.get(sent.get(i)).completeExceptionally(new java.io.IOException("refused"));
        assertThat(a).isCompleted();
        assertThat(a.join().value()).isNull();
    }

    @Test void atTheDeadlineTheSearchGoesOnWithoutTheShard() {
        Fanout f = fanout(0.1, "a", "b");
        var a = ask(f, true);
        pass(399);
        assertThat(a).isNotCompleted();
        pass(1);
        assertThat(a.join().value()).isNull();
        assertThat(open.values()).allMatch(CompletableFuture::isCancelled);
    }

    @Test void aDeadCopyIsLeftAloneAndTriedAgainLater() {
        Fanout f = fanout(0.1, "a", "b");
        for (int i = 0; i < 10; i++) { ask(f, false); if (open.containsKey("a") && !open.get("a").isDone()) open.get("a").completeExceptionally(new java.io.IOException()); open.values().forEach(o -> o.complete("ok")); pass(1); }
        assertThat(f.replicas(0).getFirst().isOpen()).isTrue();
        sent.clear();
        for (int i = 0; i < 20; i++) { ask(f, false); open.get("b").complete("ok"); pass(1); }
        assertThat(sent).containsOnly("b");
        pass(2000);
        sent.clear();
        for (int i = 0; i < 4 && !sent.contains("a"); i++) { ask(f, false); open.values().forEach(o -> o.complete("ok")); pass(1); }
        assertThat(sent).contains("a");
        assertThat(f.replicas(0).getFirst().isOpen()).isFalse();
    }

    @Test void theWaitBeforeAHedgeFollowsTheFastestCopy() {
        Fanout f = fanout(0.1, "fast", "slow");
        Replica fast = f.replicas(0).get(0), slow = f.replicas(0).get(1);
        for (int i = 0; i < 100; i++) { fast.begin(); fast.succeeded(6 * MS, now); slow.begin(); slow.succeeded(180 * MS, now); }
        assertThat(f.hedgeDelay(f.replicas(0), 400 * MS)).isEqualTo(6 * MS);
    }

    @Test void aSteadilySlowCopyGetsFewCalls() {
        Fanout f = fanout(0.1, "fast", "slow");
        int slow = 0;
        for (int i = 0; i < 300; i++) { ask(f, false); String to = sent.getLast(); if (to.equals("slow")) slow++; pass(to.equals("slow") ? 100 : 5); open.get(to).complete("ok"); }
        assertThat(slow).isBetween(1, 10);
    }

    @Test void aCancelledHedgeIsNotTakenForAFastAnswer() {
        Replica r = new Replica("a");
        for (int i = 0; i < 40; i++) { r.begin(); r.succeeded(50 * MS, now); }
        double before = r.cost(now);
        r.begin(); r.abandoned(1 * MS, now);
        assertThat(r.cost(now)).isEqualTo(before);
        r.begin(); r.abandoned(300 * MS, now);
        assertThat(r.cost(now)).isGreaterThan(before);
    }

    // ---------- putting the shards together ----------

    private static ResultMerger.Found found(int shard, long id, double score, long print) { return new ResultMerger.Found(shard, new Hit(id, score, score, 0, print)); }

    @Test void mergesByScoreAndThenByPage() {
        var m = ResultMerger.merge(List.of(found(0, 9, 3, 0), found(0, 2, 1, 0), found(1, 4, 3, 0), found(1, 5, 2, 0)), 0, 3);
        assertThat(m.page()).extracting(x -> x.hit().pageId()).containsExactly(4L, 9L, 5L);
    }

    @Test void showsOneOfSeveralCopiesAlsoAcrossPagesOfResults() {
        var all = List.of(found(0, 1, 5, 0xff00L), found(1, 2, 4, 0xff01L), found(0, 3, 3, 0x7L << 40 | 0xffL), found(1, 4, 2, -1L));
        assertThat(ResultMerger.merge(all, 0, 2)).satisfies(m -> { assertThat(m.page()).extracting(x -> x.hit().pageId()).containsExactly(1L, 3L); assertThat(m.duplicates()).isEqualTo(1); });
        assertThat(ResultMerger.merge(all, 2, 2).page()).extracting(x -> x.hit().pageId()).containsExactly(4L);
        assertThat(ResultMerger.merge(all, 50, 10).page()).isEmpty();
    }
}
