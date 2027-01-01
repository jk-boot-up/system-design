package com.jkbootup.leaderboard.bench;

import com.jkbootup.leaderboard.core.RankKey;
import com.jkbootup.leaderboard.core.RankSummary;
import com.jkbootup.leaderboard.core.RankedSkipList;
import com.jkbootup.leaderboard.core.ShardRouter;
import com.jkbootup.leaderboard.core.Standing;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.SplittableRandom;
import java.util.TreeSet;
import java.util.function.IntConsumer;

/**
 * Numbers for the decision records: the skip list against simpler structures, and the two ways to cut a board. Not a JMH benchmark; each line is the best of
 * five rounds after a warm-up, good enough to tell 1 microsecond from 1 millisecond, which is all the decisions need.
 */
public final class CoreBench {
    private static final long SEED = 42;
    private static long sink;

    public static void main(String[] args) {
        System.out.printf("Java %s, %d processors, seed %d%n", Runtime.version(), Runtime.getRuntime().availableProcessors(), SEED);
        story();
        for (int n : new int[] {1_000, 100_000, 1_000_000}) structures(n);
        estimate(1_000_000);
        sharding(200_000, 1_000_000);
        if (sink == 1) System.out.println();
    }

    /** The small board that the walkthrough draws, so that its numbers come from the code. */
    private static void story() {
        String[] names = {"mira", "otto", "zuri", "kenji", "lena", "noor", "tao", "wren"};
        long[] scores = {840, 840, 910, 620, 700, 780, 560, 655};
        RankedSkipList list = new RankedSkipList(new SplittableRandom(2851));
        ShardRouter router = new ShardRouter(4);
        System.out.println("\nThe board of the walkthrough");
        for (int i = 0; i < names.length; i++) {
            Standing s = new Standing(names[i], RankKey.encode(scores[i], 36_910 - (names[i].equals("otto") ? 5 : 0)));
            list.insert(s);
            System.out.printf("  %-6s score %d key %d shard %d%n", names[i], scores[i], s.key(), router.shardOf(names[i]));
        }
        list.lanes().forEach(l -> System.out.println("  " + l));
        Standing kenji = new Standing("kenji", RankKey.encode(620, 36_910)), better = new Standing("kenji", RankKey.encode(800, 37_200));
        System.out.println("  ahead of kenji: " + list.countAhead(kenji));
        list.remove(kenji);
        list.insert(better);
        System.out.println("  kenji improves to 800, key " + better.key() + ", ahead: " + list.countAhead(better));
        list.lanes().forEach(l -> System.out.println("  " + l));
    }

    private static List<Standing> players(int n) {
        SplittableRandom random = new SplittableRandom(SEED);
        List<Standing> all = new ArrayList<>(n);
        for (int i = 0; i < n; i++) all.add(new Standing("player-" + i, random.nextLong(1L << 53)));
        return all;
    }

    /** @return nanoseconds per operation */
    private static double measure(int operations, IntConsumer work) {
        double best = Double.MAX_VALUE;
        for (int round = 0; round < 6; round++) {
            long t = System.nanoTime();
            for (int i = 0; i < operations; i++) work.accept(i);
            double each = (System.nanoTime() - t) / (double) operations;
            if (round > 0) best = Math.min(best, each);
        }
        return best;
    }

    private static void line(String what, double ns) { System.out.printf(Locale.ROOT, "  %-58s %,14.0f ns%n", what, ns); }

    private static void structures(int n) {
        System.out.printf("%n%,d players%n", n);
        List<Standing> all = players(n);
        SplittableRandom random = new SplittableRandom(SEED + 1);
        int[] pick = random.ints(1 << 16, 0, n).toArray();
        RankedSkipList skip = new RankedSkipList(new SplittableRandom(SEED));
        all.forEach(skip::insert);
        TreeSet<Standing> tree = new TreeSet<>(all);
        Standing[] sorted = all.toArray(Standing[]::new);
        Arrays.sort(sorted);

        line("skip list: move a player (remove and insert)", measure(20_000, i -> {
            Standing s = all.get(pick[i]);
            skip.remove(s);
            skip.insert(s);
        }));
        line("skip list: rank of a player", measure(20_000, i -> sink += skip.countAhead(all.get(pick[i]))));
        line("skip list: ten players from a random place on", measure(20_000, i -> sink += skip.range(pick[i], 10).size()));
        int few = Math.max(5, 2_000_000 / n);
        line("tree set: rank of a player (walks everybody ahead)", measure(few, i -> sink += tree.headSet(all.get(pick[i])).size()));
        line("sorted array: rank of a player (binary search)", measure(20_000, i -> sink += Arrays.binarySearch(sorted, all.get(pick[i]))));
        line("sorted array: move a player to the front (shifts the rest)", measure(few, i -> {
            int at = pick[i];
            Standing s = sorted[at];
            System.arraycopy(sorted, 0, sorted, 1, at);
            sorted[0] = s;
            System.arraycopy(sorted, 1, sorted, 0, at);
            sorted[at] = s;
        }));
    }

    private static void estimate(int n) {
        List<Standing> sorted = players(n);
        sorted.sort(null);
        System.out.printf("%nEstimated rank, %,d players in 4 shards%n", n);
        ShardRouter router = new ShardRouter(4);
        List<List<Standing>> shards = new ArrayList<>();
        for (int i = 0; i < 4; i++) shards.add(new ArrayList<>());
        for (Standing s : sorted) shards.get(router.shardOf(s.player())).add(s);
        for (double epsilon : new double[] {0.10, 0.05, 0.02, 0.01}) {
            RankSummary summary = new RankSummary(shards.stream().map(s -> {
                long[] places = RankSummary.places(s.size(), epsilon), keys = new long[places.length];
                for (int i = 0; i < places.length; i++) keys[i] = s.get((int) places[i]).key();
                return new RankSummary.Sample(s.size(), places, keys);
            }).toList(), null);
            double worst = 0, sum = 0;
            for (int i = 0; i < n; i++) {
                double error = Math.abs(summary.estimateRank(sorted.get(i).key()) - (i + 1)) / (double) (i + 1);
                worst = Math.max(worst, i < 100 ? 0 : error);
                sum += error;
            }
            int kept = summary.shards().stream().mapToInt(s -> s.keys().length).sum();
            int[] pick = new SplittableRandom(3).ints(1 << 16, 0, n).toArray();
            double ns = measure(50_000, i -> sink += summary.estimateRank(sorted.get(pick[i]).key()));
            System.out.printf(Locale.ROOT, "  epsilon %.2f: keeps %,5d keys (%,6d bytes), mean error %.3f %%, worst below rank 100 %.3f %%, %.0f ns%n", epsilon, kept, kept * 16, sum / n * 100, worst * 100, ns);
        }
    }

    /**
     * The same million results, cut by player and cut by score. Scores are squeezed towards the low end as in real games: most rounds end early. The score
     * ranges are equal parts of the scale, which is what one would write down before knowing the players.
     */
    private static void sharding(int players, int results) {
        System.out.printf("%nTwo ways to cut a board, %,d players, %,d results, 4 shards%n", players, results);
        SplittableRandom random = new SplittableRandom(SEED);
        ShardRouter router = new ShardRouter(4);
        long[] best = new long[players];
        long[] byPlayer = new long[4], byScore = new long[4], livePlayer = new long[4], liveScore = new long[4];
        long improvements = 0, moves = 0;
        for (int i = 0; i < results; i++) {
            int p = random.nextInt(players);
            long score = (long) (Math.pow(random.nextDouble(), 3) * 100_000) + 1;
            if (score <= best[p]) continue;
            improvements++;
            int range = (int) Math.min(3, score / 25_000);
            byPlayer[router.shardOf("player-" + p)]++;
            byScore[range]++;
            if (best[p] > 0 && Math.min(3, best[p] / 25_000) != range) {
                moves++;
                byScore[(int) Math.min(3, best[p] / 25_000)]++;      // it must also be taken out where it was
            }
            best[p] = score;
        }
        for (int p = 0; p < players; p++) if (best[p] > 0) {
            livePlayer[router.shardOf("player-" + p)]++;
            liveScore[(int) Math.min(3, best[p] / 25_000)]++;
        }
        System.out.printf("  results that improved a best: %,d%n", improvements);
        System.out.printf("  by player: writes per shard %s, players per shard %s%n", share(byPlayer), share(livePlayer));
        System.out.printf("  by score:  writes per shard %s, players per shard %s%n", share(byScore), share(liveScore));
        System.out.printf(Locale.ROOT, "  by score:  %,d improvements (%.1f %%) moved a player to another shard%n", moves, moves * 100.0 / improvements);
    }

    private static String share(long[] counts) {
        double all = Arrays.stream(counts).sum();
        return Arrays.toString(Arrays.stream(counts).mapToObj(c -> String.format(Locale.ROOT, "%.1f %%", c * 100 / all)).toArray());
    }
}
