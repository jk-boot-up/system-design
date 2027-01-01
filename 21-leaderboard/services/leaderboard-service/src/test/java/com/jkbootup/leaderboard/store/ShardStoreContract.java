package com.jkbootup.leaderboard.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.leaderboard.core.BoardWindow;
import com.jkbootup.leaderboard.core.BoardWindow.Kind;
import com.jkbootup.leaderboard.core.BoardWindows;
import com.jkbootup.leaderboard.core.Neighbourhood;
import com.jkbootup.leaderboard.core.RankKey;
import com.jkbootup.leaderboard.core.RankSummary;
import com.jkbootup.leaderboard.core.ShardRouter;
import com.jkbootup.leaderboard.core.Standing;
import com.jkbootup.leaderboard.core.TopMerge;
import com.jkbootup.leaderboard.store.ShardStore.Entry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** What every shard store has to do. It runs against the skip list and against real Redis, so each is the proof for the other. */
@Timeout(120)
abstract class ShardStoreContract {
    static final ShardRouter ROUTER = new ShardRouter(4);
    /** Real time: Redis removes a sorted set whose board ended long ago. */
    final BoardWindow day = BoardWindows.at(Kind.DAILY, Instant.now()), week = BoardWindows.at(Kind.WEEKLY, Instant.now());
    ShardStore store;

    /** An empty store with cold shards. */
    abstract ShardStore emptyStore();
    /** What a restart without a disk does to a shard. */
    abstract void lose(int shard);

    @BeforeEach
    void start() {
        store = emptyStore();
        for (int s = 0; s < 4; s++) assertThat(store.finishLoading(s, store.beginLoading(s))).isTrue();
    }

    private void raise(String player, long key) { store.raise(player, List.of(new Entry(day, key))); }
    private List<Standing> top(BoardWindow b, int k) { return TopMerge.merge(store.heads(b, k), k); }

    @Test
    void aKeyOnlyEverRises() {
        raise("mira", 50);
        raise("mira", 40);
        assertThat(store.key(day, "mira")).hasValue(50);
        raise("mira", 60);
        raise("mira", 60);
        assertThat(top(day, 10)).containsExactly(new Standing("mira", 60));
    }

    @Test
    void oneResultCountsOnAllItsBoards() {
        store.raise("mira", List.of(new Entry(day, 5), new Entry(week, 7)));
        assertThat(store.key(day, "mira")).hasValue(5);
        assertThat(store.key(week, "mira")).hasValue(7);
        assertThat(store.key(week, "otto")).isEmpty();
    }

    @Test
    void theLargestKeysKeepEveryDigit() {
        long largest = RankKey.encode(RankKey.MAX_SCORE, 0);
        for (int i = 0; i < 20; i++) raise("p" + i, largest - i);
        List<Standing> top = top(day, 20);
        for (int i = 0; i < 20; i++) assertThat(top.get(i)).isEqualTo(new Standing("p" + i, largest - i));
        assertThat(store.key(day, "p1")).hasValue(largest - 1);
        assertThat(rank(new Standing("p7", largest - 7), 2)).isEqualTo(new Neighbourhood(8,
                List.of(new Standing("p5", largest - 5), new Standing("p6", largest - 6)), new Standing("p7", largest - 7),
                List.of(new Standing("p8", largest - 8), new Standing("p9", largest - 9))));
    }

    private Neighbourhood rank(Standing me, int radius) { return Neighbourhood.of(me, store.around(day, me, radius), radius); }

    /** Random results with many ties, compared with a list that is sorted from scratch: heads, ranks, neighbours and samples must all agree. */
    @Test
    void agreesWithASortedListOnRandomBoardsFullOfTies() {
        SplittableRandom random = new SplittableRandom(21);
        Map<String, Long> best = new HashMap<>();
        for (int i = 0; i < 3_000; i++) {
            String player = "p" + random.nextInt(800);
            long key = random.nextInt(40);
            raise(player, key);
            best.merge(player, key, Math::max);
        }
        List<Standing> all = new ArrayList<>();
        best.forEach((p, k) -> all.add(new Standing(p, k)));
        all.sort(null);

        assertThat(top(day, 100)).isEqualTo(all.subList(0, 100));
        for (int i = 0; i < all.size(); i += 7) {
            Neighbourhood n = rank(all.get(i), 4);
            assertThat(n.rank()).isEqualTo(i + 1);
            assertThat(n.above()).isEqualTo(all.subList(Math.max(0, i - 4), i));
            assertThat(n.below()).isEqualTo(all.subList(i + 1, Math.min(all.size(), i + 5)));
        }
        RankSummary.Sample[] samples = store.samples(day, 0.05).toArray(RankSummary.Sample[]::new);
        for (int s = 0; s < 4; s++) {
            int shard = s;
            List<Standing> mine = all.stream().filter(x -> ROUTER.shardOf(x.player()) == shard).toList();
            assertThat(samples[s].size()).isEqualTo(mine.size());
            assertThat(samples[s].places()).isEqualTo(RankSummary.places(mine.size(), 0.05));
            for (int i = 0; i < samples[s].places().length; i++) assertThat(samples[s].keys()[i]).isEqualTo(mine.get((int) samples[s].places()[i]).key());
        }
    }

    @Test
    void aBannedPlayerIsGoneAndALateScoreDoesNotBringThemBack() {
        raise("mira", 50);
        raise("otto", 40);
        store.ban("mira", List.of(day, week));
        raise("mira", 99);
        store.load(ROUTER.shardOf("mira"), day, List.of(new Standing("mira", 98)));
        assertThat(top(day, 10)).containsExactly(new Standing("otto", 40));
        assertThat(store.key(day, "mira")).isEmpty();
    }

    @Test
    void aShardWithoutItsDataSaysSoInsteadOfShowingAnEmptyBoard() {
        raise("mira", 50);
        lose(ROUTER.shardOf("mira"));
        assertThat(store.isWarm(ROUTER.shardOf("mira"))).isFalse();
        assertThatThrownBy(() -> store.heads(day, 10)).isInstanceOf(BoardUnavailableException.class);
        assertThatThrownBy(() -> store.key(day, "mira")).isInstanceOf(BoardUnavailableException.class);
        assertThatThrownBy(() -> store.around(day, new Standing("mira", 50), 1)).isInstanceOf(BoardUnavailableException.class);
        assertThatThrownBy(() -> store.samples(day, 0.1)).isInstanceOf(BoardUnavailableException.class);
    }

    @Test
    void fillingAShardAndNewScoresMayHappenInAnyOrder() {
        int shard = ROUTER.shardOf("mira");
        lose(shard);
        String token = store.beginLoading(shard);
        raise("mira", 70);                                                        // live, newer than the row that is still being read
        store.load(shard, day, List.of(new Standing("mira", 50)));
        assertThat(store.finishLoading(shard, token)).isTrue();
        assertThat(store.key(day, "mira")).hasValue(70);
    }

    @Test
    void aShardThatRestartedWhileBeingFilledIsNotDeclaredFull() {
        int shard = ROUTER.shardOf("mira");
        lose(shard);
        String token = store.beginLoading(shard);
        store.load(shard, day, List.of(new Standing("mira", 50)));
        lose(shard);
        assertThat(store.finishLoading(shard, token)).isFalse();
        assertThat(store.isWarm(shard)).isFalse();
    }

    @Test
    void manyWritersAtOnceLeaveExactlyTheBestOfEveryPlayer() throws Exception {
        Map<String, Long> best = new HashMap<>();
        List<Callable<Void>> writers = new ArrayList<>();
        for (int w = 0; w < 8; w++) {
            SplittableRandom random = new SplittableRandom(100 + w);
            List<Standing> results = new ArrayList<>();
            for (int i = 0; i < 500; i++) results.add(new Standing("p" + random.nextInt(100), random.nextInt(1_000_000)));
            results.forEach(r -> best.merge(r.player(), r.key(), Math::max));
            writers.add(() -> {
                for (Standing r : results) {
                    raise(r.player(), r.key());
                    List<Standing> seen = top(day, 10);                            // readers in between must never see disorder or a player twice
                    Set<String> names = new HashSet<>();
                    for (int i = 0; i < seen.size(); i++) {
                        assertThat(names.add(seen.get(i).player())).isTrue();
                        if (i > 0) assertThat(seen.get(i - 1).compareTo(seen.get(i))).isNegative();
                    }
                }
                return null;
            });
        }
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (Future<Void> f : pool.invokeAll(writers)) f.get();
        }
        List<Standing> expected = new ArrayList<>();
        best.forEach((p, k) -> expected.add(new Standing(p, k)));
        expected.sort(null);
        assertThat(top(day, 1_000)).isEqualTo(expected);
    }
}
