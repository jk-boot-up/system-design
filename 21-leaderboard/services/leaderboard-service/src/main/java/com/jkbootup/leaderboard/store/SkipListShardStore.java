package com.jkbootup.leaderboard.store;

import com.jkbootup.leaderboard.core.BoardWindow;
import com.jkbootup.leaderboard.core.RankSummary;
import com.jkbootup.leaderboard.core.RankedSkipList;
import com.jkbootup.leaderboard.core.ShardRouter;
import com.jkbootup.leaderboard.core.ShardSlice;
import com.jkbootup.leaderboard.core.Standing;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * The boards in this process: per shard and board a hash map (player to key) beside a skip list (order and positions), which is also how a Redis sorted set
 * is built. The map answers "what is my best", the list answers "how many are ahead".
 *
 * <p>One read-write lock per shard. Redis needs none because one thread does all the work; here many threads read, and the lock keeps the map and the list
 * telling the same story.
 */
public final class SkipListShardStore implements ShardStore {
    private static final class Board {
        final Map<String, Long> keys = new HashMap<>();
        final RankedSkipList order;
        Board(SplittableRandom random) { order = new RankedSkipList(random); }
    }

    private static final class Shard {
        final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
        final Map<String, Board> boards = new HashMap<>();
        final Set<String> banned = new HashSet<>();
        final SplittableRandom random;
        String loading;
        boolean warm;
        Shard(SplittableRandom random) { this.random = random; }
    }

    private final ShardRouter router;
    private final List<Shard> shards = new ArrayList<>();

    public SkipListShardStore(ShardRouter router, long seed) {
        this.router = router;
        SplittableRandom random = new SplittableRandom(seed);
        for (int i = 0; i < router.shards(); i++) shards.add(new Shard(random.split()));
    }

    @Override public int shards() { return shards.size(); }

    @Override
    public void raise(String player, List<Entry> entries) {
        Shard s = shards.get(router.shardOf(player));
        write(s, () -> {
            for (Entry e : entries) raise(s, e.board(), player, e.key());
            return null;
        });
    }

    private static void raise(Shard s, BoardWindow window, String player, long key) {
        if (s.banned.contains(player)) return;
        Board b = s.boards.computeIfAbsent(window.id(), id -> new Board(s.random));
        Long old = b.keys.get(player);
        if (old != null && old >= key) return;
        if (old != null) b.order.remove(new Standing(player, old));
        b.order.insert(new Standing(player, key));
        b.keys.put(player, key);
    }

    @Override
    public void ban(String player, List<BoardWindow> boards) {
        Shard s = shards.get(router.shardOf(player));
        write(s, () -> {
            s.banned.add(player);
            for (BoardWindow w : boards) {
                Board b = s.boards.get(w.id());
                Long old = b == null ? null : b.keys.remove(player);
                if (old != null) b.order.remove(new Standing(player, old));
            }
            return null;
        });
    }

    @Override
    public OptionalLong key(BoardWindow board, String player) {
        return read(shards.get(router.shardOf(player)), board, b -> {
            Long k = b == null ? null : b.keys.get(player);
            return k == null ? OptionalLong.empty() : OptionalLong.of(k);
        });
    }

    @Override
    public List<List<Standing>> heads(BoardWindow board, int k) {
        return shards.stream().map(s -> read(s, board, b -> b == null ? List.<Standing>of() : b.order.range(0, k))).toList();
    }

    @Override
    public List<ShardSlice> around(BoardWindow board, Standing point, int radius) {
        return shards.stream().map(s -> read(s, board, b -> {
            if (b == null) return new ShardSlice(0, List.of(), List.of());
            int ahead = b.order.countAhead(point), from = Math.max(0, ahead - radius);
            List<Standing> below = b.order.range(ahead, radius + 1).stream().filter(x -> !x.player().equals(point.player())).limit(radius).toList();
            return new ShardSlice(ahead, b.order.range(from, ahead - from), below);
        })).toList();
    }

    @Override
    public List<RankSummary.Sample> samples(BoardWindow board, double epsilon) {
        return shards.stream().map(s -> read(s, board, b -> {
            long[] places = RankSummary.places(b == null ? 0 : b.order.size(), epsilon), keys = new long[places.length];
            for (int i = 0; i < places.length; i++) keys[i] = b.order.range((int) places[i], 1).getFirst().key();
            return new RankSummary.Sample(b == null ? 0 : b.order.size(), places, keys);
        })).toList();
    }

    @Override
    public Set<Integer> reachable() {
        Set<Integer> all = new HashSet<>();
        for (int i = 0; i < shards.size(); i++) all.add(i);
        return all;
    }

    @Override public boolean isWarm(int shard) { return shards.get(shard).warm; }

    @Override
    public String beginLoading(int shard) {
        Shard s = shards.get(shard);
        return write(s, () -> s.loading = UUID.randomUUID().toString());
    }

    @Override
    public void load(int shard, BoardWindow board, List<Standing> rows) {
        Shard s = shards.get(shard);
        write(s, () -> {
            for (Standing r : rows) raise(s, board, r.player(), r.key());
            return null;
        });
    }

    @Override
    public void loadBans(int shard, List<String> players) {
        Shard s = shards.get(shard);
        write(s, () -> s.banned.addAll(players));
    }

    @Override
    public boolean finishLoading(int shard, String token) {
        Shard s = shards.get(shard);
        return write(s, () -> {
            if (!token.equals(s.loading)) return false;
            s.loading = null;
            return s.warm = true;
        });
    }

    /** Forgets everything, as a restarted Redis would. */
    public void lose(int shard) {
        Shard s = shards.get(shard);
        write(s, () -> {
            s.boards.clear();
            s.banned.clear();
            s.loading = null;
            return s.warm = false;
        });
    }

    @Override public void close() {}

    private interface Reading<T> { T from(Board boardOrNull); }

    private static <T> T read(Shard s, BoardWindow board, Reading<T> reading) {
        s.lock.readLock().lock();
        try {
            if (!s.warm) throw new BoardUnavailableException("a shard is not filled yet");
            return reading.from(s.boards.get(board.id()));
        } finally {
            s.lock.readLock().unlock();
        }
    }

    private static <T> T write(Shard s, Supplier<T> change) {
        s.lock.writeLock().lock();
        try {
            return change.get();
        } finally {
            s.lock.writeLock().unlock();
        }
    }
}
