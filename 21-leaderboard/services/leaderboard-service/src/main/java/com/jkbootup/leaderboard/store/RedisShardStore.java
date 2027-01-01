package com.jkbootup.leaderboard.store;

import com.jkbootup.leaderboard.core.BoardWindow;
import com.jkbootup.leaderboard.core.RankSummary;
import com.jkbootup.leaderboard.core.ShardRouter;
import com.jkbootup.leaderboard.core.ShardSlice;
import com.jkbootup.leaderboard.core.Standing;
import com.jkbootup.leaderboard.store.RedisNode.Script;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisLoadingException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.IntFunction;

/**
 * The boards as Redis sorted sets, {@code lb:{s2}:daily-2026-12-31}. The part in braces is a hash tag: everything of one shard stays on one node, also
 * if the nodes become a Redis Cluster, and so one script may touch all boards of a player at once.
 *
 * <p>Reads that need every shard are sent to all of them at the same time and take as long as the slowest one.
 */
public final class RedisShardStore implements ShardStore {
    private static final Script APPLY = Script.load("apply"), LOAD = Script.load("load"), BAN = Script.load("ban"), TOP = Script.load("top"),
            AROUND = Script.load("around"), SAMPLE = Script.load("sample"), WARM = Script.load("warm");
    /** A closed board is read from PostgreSQL; its sorted sets only wait for stragglers. */
    static final Duration KEEP_AFTER_END = Duration.ofHours(1);

    private final List<RedisNode> nodes;
    private final ShardRouter router;
    private final Duration timeout;

    public RedisShardStore(List<String> addresses, ShardRouter router, Duration timeout) {
        this.nodes = addresses.stream().map(a -> new RedisNode(a, timeout)).toList();
        this.router = router;
        this.timeout = timeout;
    }

    @Override public int shards() { return router.shards(); }

    private RedisNode node(int shard) { return nodes.get(shard % nodes.size()); }

    static String boardKey(int shard, BoardWindow board) { return "lb:{s" + shard + "}:" + board.id(); }
    private static String bannedKey(int shard) { return "lb:{s" + shard + "}:banned"; }
    static String warmKey(int shard) { return "lb:{s" + shard + "}:warm"; }
    private static String loadingKey(int shard) { return "lb:{s" + shard + "}:loading"; }
    private static String expiry(BoardWindow b) { return Long.toString(b.end().plus(KEEP_AFTER_END).getEpochSecond()); }

    @Override
    public void raise(String player, List<Entry> entries) {
        if (entries.isEmpty()) return;
        int shard = router.shardOf(player), n = entries.size();
        List<String> keys = new ArrayList<>(n + 1);
        keys.add(bannedKey(shard));
        String[] args = new String[1 + 2 * n];
        args[0] = player;
        for (int i = 0; i < n; i++) {
            keys.add(boardKey(shard, entries.get(i).board()));
            args[1 + i] = Long.toString(entries.get(i).key());
            args[1 + n + i] = expiry(entries.get(i).board());
        }
        await(node(shard).run(APPLY, keys, args));
    }

    @Override
    public void ban(String player, List<BoardWindow> boards) {
        int shard = router.shardOf(player);
        List<String> keys = new ArrayList<>(List.of(bannedKey(shard)));
        for (BoardWindow b : boards) keys.add(boardKey(shard, b));
        await(node(shard).run(BAN, keys, player));
    }

    @Override
    public OptionalLong key(BoardWindow board, String player) {
        int shard = router.shardOf(player);
        var redis = node(shard).commands();
        CompletionStage<Long> warm = redis.exists(warmKey(shard));
        CompletionStage<Double> score = redis.zscore(boardKey(shard, board), player);
        Double found = await(score);
        if (found == null && await(warm) == 0) throw cold(shard);      // "not on the board" may only be said by a filled shard
        return found == null ? OptionalLong.empty() : OptionalLong.of(found.longValue());      // whole and below 2^53, so exact
    }

    @Override
    public List<List<Standing>> heads(BoardWindow board, int k) {
        return onEveryShard(s -> node(s).run(TOP, List.of(warmKey(s), boardKey(s, board)), Integer.toString(k)))
                .stream().map(r -> standings(r, 1, r.size())).toList();
    }

    @Override
    public List<ShardSlice> around(BoardWindow board, Standing point, int radius) {
        return onEveryShard(s -> node(s).run(AROUND, List.of(warmKey(s), boardKey(s, board)), Long.toString(point.key()), point.player(), Integer.toString(radius)))
                .stream().map(r -> {
                    int split = 3 + 2 * Integer.parseInt(r.get(2));
                    List<Standing> below = standings(r, split, r.size()).stream().filter(x -> !x.player().equals(point.player())).limit(radius).toList();
                    return new ShardSlice(Long.parseLong(r.get(1)), standings(r, 3, split), below);
                }).toList();
    }

    @Override
    public List<RankSummary.Sample> samples(BoardWindow board, double epsilon) {
        return onEveryShard(s -> node(s).run(SAMPLE, List.of(warmKey(s), boardKey(s, board)), Double.toString(epsilon))).stream().map(r -> {
            int n = (r.size() - 2) / 2;
            long[] places = new long[n], keys = new long[n];
            for (int i = 0; i < n; i++) {
                places[i] = Long.parseLong(r.get(2 + 2 * i));
                keys[i] = number(r.get(3 + 2 * i));
            }
            return new RankSummary.Sample(Long.parseLong(r.get(1)), places, keys);
        }).toList();
    }

    @Override
    public Set<Integer> reachable() {
        List<Boolean> up = nodes.stream().map(RedisNode::ping).toList();
        Set<Integer> out = new HashSet<>();
        for (int s = 0; s < shards(); s++) if (up.get(s % nodes.size())) out.add(s);
        return out;
    }

    @Override public boolean isWarm(int shard) { return await(node(shard).commands().exists(warmKey(shard))) == 1; }

    @Override
    public String beginLoading(int shard) {
        String token = UUID.randomUUID().toString();
        await(node(shard).commands().set(loadingKey(shard), token));
        return token;
    }

    @Override
    public void load(int shard, BoardWindow board, List<Standing> rows) {
        if (rows.isEmpty()) return;
        String[] args = new String[1 + 2 * rows.size()];
        args[0] = expiry(board);
        for (int i = 0; i < rows.size(); i++) {
            args[1 + 2 * i] = Long.toString(rows.get(i).key());
            args[2 + 2 * i] = rows.get(i).player();
        }
        await(node(shard).run(LOAD, List.of(bannedKey(shard), boardKey(shard, board)), args));
    }

    @Override
    public void loadBans(int shard, List<String> players) {
        if (!players.isEmpty()) await(node(shard).commands().sadd(bannedKey(shard), players.toArray(String[]::new)));
    }

    @Override
    public boolean finishLoading(int shard, String token) {
        return "1".equals(await(node(shard).run(WARM, List.of(warmKey(shard), loadingKey(shard)), token)).getFirst());
    }

    @Override public void close() { nodes.forEach(RedisNode::close); }

    private List<List<String>> onEveryShard(IntFunction<CompletionStage<List<String>>> call) {
        List<CompletionStage<List<String>>> sent = new ArrayList<>();
        for (int s = 0; s < shards(); s++) sent.add(call.apply(s));
        List<List<String>> answers = new ArrayList<>();
        for (int s = 0; s < sent.size(); s++) {
            List<String> answer = await(sent.get(s));
            if ("-1".equals(answer.getFirst())) throw cold(s);
            answers.add(answer);
        }
        return answers;
    }

    private static BoardUnavailableException cold(int shard) { return new BoardUnavailableException("shard " + shard + " is not filled yet"); }

    private <T> T await(CompletionStage<T> answer) {
        try {
            return answer.toCompletableFuture().get(timeout.toMillis() * 2, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BoardUnavailableException("interrupted", e);
        } catch (ExecutionException | TimeoutException e) {
            // Redis answered, and the answer was "I cannot do that": a full memory or a mistake in a script. Falling back quietly would hide it.
            if (e.getCause() instanceof RedisCommandExecutionException refused && !(refused instanceof RedisLoadingException)) throw new IllegalStateException(refused);
            throw new BoardUnavailableException("Redis did not answer: " + (e.getCause() == null ? "timeout" : e.getCause().getMessage()), e);
        }
    }

    private static List<Standing> standings(List<String> r, int from, int to) {
        List<Standing> out = new ArrayList<>((to - from) / 2);
        for (int i = from; i < to; i += 2) out.add(new Standing(r.get(i), number(r.get(i + 1))));
        return out;
    }

    /** Redis prints large scores either in full or like 9.007199254740991e+15; both are exact. */
    private static long number(String score) { return new BigDecimal(score).longValueExact(); }
}
