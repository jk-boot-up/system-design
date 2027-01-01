package com.jkbootup.cache.node;

import com.jkbootup.cache.cluster.ClusterMap;
import com.jkbootup.cache.cluster.NodeInfo;
import com.jkbootup.cache.resp.RespWriter;
import com.jkbootup.cache.store.CacheStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Turns commands into calls on the store. Checks the arguments, then whether this node may answer for the key at all. */
final class CommandHandler {
    private static final int MAX_KEY = 250;

    /** A refusal with its text; thrown so that no command can forget to stop after it. */
    private static final class Refused extends RuntimeException {
        Refused(String message) {
            super(message, null, false, false);
        }
    }

    private final CacheNode node;
    private final CacheStore store;

    CommandHandler(CacheNode node) {
        this.node = node;
        this.store = node.store;
    }

    void handle(byte[][] args, RespWriter out) throws IOException {
        long start = System.nanoTime();
        String name = text(args[0]).toUpperCase(Locale.ROOT);
        String label = name;
        try {
            switch (name) {
                case "GET" -> get(args, out);
                case "GETR" -> getFromCopy(args, out);
                case "GETL" -> getOrLease(args, out);
                case "LEASE" -> lease(args, out);
                case "SET" -> set(args, out);
                case "SETL" -> setWithLease(args, out);
                case "DEL" -> delete(args, out);
                case "PTTL" -> remaining(args, out);
                case "REPL" -> copy(args, out);
                case "GOSSIP" -> {
                    count(args, 2);
                    out.bulk(node.gossip(text(args[1])));
                }
                case "CLUSTER" -> cluster(args, out);
                case "HOTKEYS" -> hotKeys(out);
                case "DBSIZE" -> out.integer(store.size());
                case "INFO" -> out.bulk(info());
                case "PING" -> out.status("PONG");
                case "AUTH" -> out.status("OK");
                case "COMMAND", "CONFIG" -> out.array(0);        // redis-cli and redis-benchmark ask; an empty answer satisfies them
                default -> {
                    label = "unknown";                           // never a label from outside: it would fill the metrics
                    throw new Refused("ERR unknown command");
                }
            }
        } catch (Refused e) {
            node.metrics.errors.increment();
            out.error(e.getMessage());
        } catch (IllegalArgumentException e) {
            node.metrics.errors.increment();
            out.error("ERR " + e.getMessage());
        }
        node.metrics.command(label, System.nanoTime() - start);
    }

    // ---------- values ----------

    private void get(byte[][] args, RespWriter out) throws IOException {
        count(args, 2);
        String key = key(args[1]);
        owned(key);
        node.hotKeys.record(key);
        CacheStore.Value v = store.get(key);
        out.bulk(v == null ? null : v.bytes());
    }

    /** A read from the copy, when the owner does not answer. May be older than the owner's value by what is still on its way. */
    private void getFromCopy(byte[][] args, RespWriter out) throws IOException {
        count(args, 2);
        String key = key(args[1]);
        CacheNode.View view = serving();
        if (!node.self.equals(view.map().replica(key)) && !node.self.equals(view.map().primary(key))) throw moved(view.map(), key);
        CacheStore.Value v = store.get(key);
        out.bulk(v == null ? null : v.bytes());
    }

    private void getOrLease(byte[][] args, RespWriter out) throws IOException {
        count(args, 2);
        String key = key(args[1]);
        owned(key);
        node.hotKeys.record(key);
        CacheStore.Lookup look = store.getOrLease(key, node.config.leaseMillis());
        if (look.value() != null) {
            out.array(4);
            out.bulk("HIT");
            out.bulk(look.value().bytes());
            out.integer(look.value().remainingMillis());
            out.integer(node.hotKeys.isHot(key) ? 1 : 0);
        } else if (look.token() != 0) {
            out.array(2);
            out.bulk("LEASE");
            out.integer(look.token());
        } else {
            out.array(1);
            out.bulk("WAIT");
        }
    }

    private void lease(byte[][] args, RespWriter out) throws IOException {
        count(args, 2);
        String key = key(args[1]);
        owned(key);
        out.integer(store.lease(key, node.config.leaseMillis()));
    }

    private void set(byte[][] args, RespWriter out) throws IOException {
        if (args.length != 3 && args.length != 5) throw new Refused("ERR use SET key value [PX milliseconds]");
        long ttl = 0;
        if (args.length == 5) {
            String unit = text(args[3]).toUpperCase(Locale.ROOT);
            if (!unit.equals("PX") && !unit.equals("EX")) throw new Refused("ERR use SET key value [PX milliseconds]");
            ttl = number(args[4]) * (unit.equals("EX") ? 1000 : 1);
            if (ttl <= 0) throw new Refused("ERR the time to live must be positive");
        }
        String key = key(args[1]);
        value(args[2]);
        ClusterMap map = owned(key);
        long version = store.put(key, args[2], ttl);
        node.replicator.set(map.replica(key), key, new CacheStore.Value(args[2], version, ttl == 0 ? -1 : ttl));
        out.status("OK");
    }

    private void setWithLease(byte[][] args, RespWriter out) throws IOException {
        count(args, 5);
        String key = key(args[1]);
        value(args[3]);
        long ttl = number(args[4]);
        ClusterMap map = owned(key);
        long version = store.putWithLease(key, number(args[2]), args[3], ttl);
        if (version != 0) node.replicator.set(map.replica(key), key, new CacheStore.Value(args[3], version, ttl == 0 ? -1 : ttl));
        out.integer(version != 0 ? 1 : 0);
    }

    private void delete(byte[][] args, RespWriter out) throws IOException {
        count(args, 2);
        String key = key(args[1]);
        ClusterMap map = owned(key);
        CacheStore.Deleted d = store.delete(key);
        // Also when it was not here: the copy may have it, if this node restarted a moment ago.
        if (!node.replicator.delete(map.replica(key), key, d.version()))
            throw new Refused("NOREPL deleted here, but the copy did not confirm; delete again later");
        out.integer(d.existed() ? 1 : 0);
    }

    private void remaining(byte[][] args, RespWriter out) throws IOException {
        count(args, 2);
        String key = key(args[1]);
        owned(key);
        CacheStore.Value v = store.peek(key);
        out.integer(v == null ? -2 : v.remainingMillis());
    }

    /** From another node: REPL SET key value ttl version, or REPL DEL key version. */
    private void copy(byte[][] args, RespWriter out) throws IOException {
        String what = args.length > 1 ? text(args[1]).toUpperCase(Locale.ROOT) : "";
        if (what.equals("SET")) {
            count(args, 6);
            value(args[3]);
            out.integer(store.putCopy(key(args[2]), args[3], number(args[4]), number(args[5])) ? 1 : 0);
        } else if (what.equals("DEL")) {
            count(args, 4);
            out.integer(store.deleteCopy(key(args[2]), number(args[3])) ? 1 : 0);
        } else {
            throw new Refused("ERR use REPL SET or REPL DEL");
        }
    }

    // ---------- the cluster ----------

    private void cluster(byte[][] args, RespWriter out) throws IOException {
        String what = args.length > 1 ? text(args[1]).toUpperCase(Locale.ROOT) : "";
        ClusterMap map = node.view().map();
        if (what.equals("MAP")) {
            out.bulk(map.encode());
        } else if (what.equals("OWNERS") && args.length == 3 && map.epoch() > 0) {
            String key = key(args[2]);
            NodeInfo copy = map.replica(key);
            out.array(2);
            out.bulk(map.primary(key).id());
            out.bulk(copy == null ? "" : copy.id());
        } else {
            throw new Refused("ERR use CLUSTER MAP or CLUSTER OWNERS key");
        }
    }

    private void hotKeys(RespWriter out) throws IOException {
        var hot = node.hotKeys.current();
        out.array(hot.size() * 2);
        for (var e : hot.entrySet()) {
            out.bulk(e.getKey());
            out.integer(e.getValue());
        }
    }

    private String info() {
        CacheNode.View view = node.view();
        return "node:" + node.self.id() + "\r\nepoch:" + view.map().epoch() + "\r\nserving:" + view.serving() + "\r\nentries:" + store.size()
                + "\r\nbytes:" + store.bytes() + "\r\ncapacity:" + node.config.capacityBytes() + "\r\npolicy:" + node.config.policy()
                + "\r\nhits:" + store.stats.hits.sum() + "\r\nmisses:" + store.stats.misses.sum() + "\r\nevictions:"
                + store.stats.evictions.sum() + "\r\n";
    }

    // ---------- checks ----------

    private CacheNode.View serving() {
        CacheNode.View view = node.view();
        if (view.serving()) return view;
        node.metrics.fenced.increment();
        throw new Refused("CLUSTERDOWN this node cannot hear a majority of the voters");
    }

    private ClusterMap owned(String key) {
        CacheNode.View view = serving();
        if (!node.self.equals(view.map().primary(key))) throw moved(view.map(), key);
        return view.map();
    }

    private Refused moved(ClusterMap map, String key) {
        node.metrics.moved.increment();
        return new Refused("MOVED " + map.primary(key).address() + " " + map.epoch());
    }

    private static void count(byte[][] args, int n) {
        if (args.length != n) throw new Refused("ERR wrong number of arguments");
    }

    private static String key(byte[] raw) {
        if (raw.length == 0 || raw.length > MAX_KEY) throw new Refused("ERR a key has 1 to " + MAX_KEY + " bytes");
        for (byte b : raw) if (b >= 0 && b <= ' ') throw new Refused("ERR a key has no spaces or control characters");
        return text(raw);
    }

    private void value(byte[] raw) {
        if (raw.length > store.maxValueBytes()) throw new Refused("TOOBIG a value has at most " + store.maxValueBytes() + " bytes here");
    }

    private static long number(byte[] raw) {
        try {
            long n = Long.parseLong(text(raw));
            if (n >= 0) return n;
        } catch (NumberFormatException e) {
            // the same answer for both
        }
        throw new Refused("ERR not a number that is zero or more");
    }

    private static String text(byte[] raw) {
        return new String(raw, StandardCharsets.UTF_8);
    }
}
