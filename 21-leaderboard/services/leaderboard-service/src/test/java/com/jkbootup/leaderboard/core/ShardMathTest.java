package com.jkbootup.leaderboard.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Cutting a board into shards must not change any answer. */
class ShardMathTest {
    private static List<Standing> players(int n, long seed, long distinctKeys) {
        SplittableRandom random = new SplittableRandom(seed);
        List<Standing> all = new ArrayList<>();
        for (int i = 0; i < n; i++) all.add(new Standing("p" + i, random.nextLong(distinctKeys)));
        all.sort(null);
        return all;
    }

    private static List<List<Standing>> cut(List<Standing> sorted, ShardRouter router) {
        List<List<Standing>> shards = new ArrayList<>();
        for (int i = 0; i < router.shards(); i++) shards.add(new ArrayList<>());
        for (Standing s : sorted) shards.get(router.shardOf(s.player())).add(s);
        return shards;
    }

    @Test
    void theHomeShardOfAPlayerNeverChanges() {
        // Written down on purpose: another hash function would send every player to a shard that does not know them.
        ShardRouter r = new ShardRouter(4);
        assertThat(List.of(r.shardOf("mira"), r.shardOf("otto"), r.shardOf("zuri"), r.shardOf("kenji"))).isEqualTo(EXPECTED_HOMES);
    }
    private static final List<Integer> EXPECTED_HOMES = List.of(0, 3, 1, 3);       // computed apart from this code

    @Test
    void playersSpreadEvenlyOverTheShards() {
        ShardRouter router = new ShardRouter(8);
        int[] count = new int[8];
        for (int i = 0; i < 80_000; i++) count[router.shardOf("player-" + i)]++;
        for (int c : count) assertThat(c).isCloseTo(10_000, within(500));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 4, 7})
    void theMergedTopIsTheTopOfTheWholeBoard(int shards) {
        List<Standing> all = players(5_000, shards, 300);
        for (int k : new int[] {1, 10, 100}) {
            List<List<Standing>> heads = cut(all, new ShardRouter(shards)).stream().map(s -> s.subList(0, Math.min(k, s.size()))).toList();
            assertThat(TopMerge.merge(heads, k)).isEqualTo(all.subList(0, k));
        }
    }

    @Test
    void mergingNothingGivesNothing() {
        assertThat(TopMerge.merge(List.of(List.of(), List.of()), 10)).isEmpty();
        assertThat(TopMerge.merge(List.of(), 10)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 4})
    void positionsInTheShardsAddUpToTheRank(int shards) {
        List<Standing> all = players(2_000, 5, 150);
        List<List<Standing>> cut = cut(all, new ShardRouter(shards));
        for (int i = 0; i < all.size(); i += 13) {
            Standing me = all.get(i);
            List<ShardSlice> slices = cut.stream().map(s -> slice(s, me, 3)).toList();
            Neighbourhood n = Neighbourhood.of(me, slices, 3);
            assertThat(n.rank()).isEqualTo(i + 1);
            assertThat(n.above()).isEqualTo(all.subList(Math.max(0, i - 3), i));
            assertThat(n.below()).isEqualTo(all.subList(i + 1, Math.min(all.size(), i + 4)));
        }
    }

    private static ShardSlice slice(List<Standing> shard, Standing me, int radius) {
        List<Standing> above = shard.stream().filter(s -> s.compareTo(me) < 0).toList(), below = shard.stream().filter(s -> s.compareTo(me) > 0).toList();
        return new ShardSlice(above.size(), above.subList(Math.max(0, above.size() - radius), above.size()), below.subList(0, Math.min(radius, below.size())));
    }

    private static RankSummary summary(List<Standing> all, int shards, double epsilon) {
        return new RankSummary(cut(all, new ShardRouter(shards)).stream().map(s -> {
            long[] places = RankSummary.places(s.size(), epsilon), keys = new long[places.length];
            for (int i = 0; i < places.length; i++) keys[i] = s.get((int) places[i]).key();
            return new RankSummary.Sample(s.size(), places, keys);
        }).toList(), Instant.EPOCH);
    }

    /** The promise of the class comment, checked for every player of a board of 100,000: never off by more than half of epsilon. */
    @ParameterizedTest
    @CsvSource({"0.02, 4", "0.05, 4", "0.10, 1", "0.02, 16"})
    void anEstimatedRankIsNeverFurtherOffThanPromised(double epsilon, int shards) {
        List<Standing> all = players(100_000, 9, 1L << 50);
        RankSummary s = summary(all, shards, epsilon);
        assertThat(s.size()).isEqualTo(100_000);
        for (int i = 0; i < all.size(); i++) {
            long rank = i + 1, estimate = s.estimateRank(all.get(i).key());
            assertThat(Math.abs(estimate - rank)).as("rank %d, estimate %d", rank, estimate).isLessThanOrEqualTo(Math.round(rank * epsilon / 2) + 1);
        }
    }

    @Test
    void theHeadOfTheBoardIsEstimatedWithoutAnyError() {
        List<Standing> all = players(100_000, 10, 1L << 50);
        RankSummary s = summary(all, 1, 0.02);
        for (int i = 0; i < 50; i++) assertThat(s.estimateRank(all.get(i).key())).isEqualTo(i + 1);
    }

    @Test
    void theSummaryStaysSmallHoweverLongTheBoardIs() {
        assertThat(RankSummary.places(0, 0.02)).isEmpty();
        assertThat(RankSummary.places(1, 0.02)).containsExactly(0);
        assertThat(RankSummary.places(3, 0.02)).containsExactly(0, 1, 2);
        assertThat(RankSummary.places(250_000, 0.02).length).isLessThan(600);
        assertThat(RankSummary.places(25_000_000, 0.02).length).isLessThan(850);
        assertThatThrownBy(() -> RankSummary.places(10, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anEmptyBoardPutsEverybodyInFront() {
        assertThat(new RankSummary(List.of(new RankSummary.Sample(0, new long[0], new long[0])), Instant.EPOCH).estimateRank(5)).isEqualTo(1);
    }
}
