package com.jkbootup.objects.service;

import com.jkbootup.objects.nodes.ShardStore;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;

/** Storage nodes in memory that can be switched off, slowed down, emptied and damaged. They keep the contract of the real node. */
class FakeNodes implements ShardStore {
    private static final Comparator<ShardId> ORDER = Comparator.comparing(ShardId::blob).thenComparingInt(ShardId::stripe).thenComparingInt(ShardId::index);
    final Map<Integer, ConcurrentSkipListMap<ShardId, byte[]>> data = new ConcurrentHashMap<>();
    final Map<Integer, Map<ShardId, Integer>> crcs = new ConcurrentHashMap<>();
    final Set<Integer> down = ConcurrentHashMap.newKeySet();
    final Map<Integer, Long> delay = new ConcurrentHashMap<>();
    final List<Integer> reads = java.util.Collections.synchronizedList(new ArrayList<>());

    void reset() { data.clear(); crcs.clear(); down.clear(); delay.clear(); reads.clear(); }

    private ConcurrentSkipListMap<ShardId, byte[]> node(StorageNodeRef n) throws IOException {
        Long d = delay.get(n.id());
        if (d != null) try { Thread.sleep(d); } catch (InterruptedException e) { throw new IOException(e); }
        if (down.contains(n.id())) throw new IOException("node " + n.id() + " is off");
        return data.computeIfAbsent(n.id(), k -> new ConcurrentSkipListMap<>(ORDER));
    }

    private boolean good(int node, ShardId id) {
        byte[] b = data.getOrDefault(node, new ConcurrentSkipListMap<>(ORDER)).get(id);
        return b != null && BlobWriter.crc(b, 0, b.length) == crcs.get(node).get(id);
    }

    void damage(int node, ShardId id) { data.get(node).get(id)[0] ^= 1; }
    int shards(int node) { return data.containsKey(node) ? data.get(node).size() : 0; }
    int total() { return data.values().stream().mapToInt(Map::size).sum(); }

    @Override public void put(StorageNodeRef n, ShardId id, byte[] b, int offset, int length, int crc, boolean replace) throws IOException {
        var m = node(n);
        crcs.computeIfAbsent(n.id(), k -> new ConcurrentHashMap<>()).put(id, crc);
        m.put(id, Arrays.copyOfRange(b, offset, offset + length));
    }
    @Override public byte[] get(StorageNodeRef n, ShardId id) throws IOException {
        byte[] b = node(n).get(id);
        reads.add(id.index());
        if (b == null) throw new ShardGone("missing", false);
        if (!good(n.id(), id)) throw new ShardGone("corrupt", true);
        return b.clone();
    }
    @Override public void delete(StorageNodeRef n, ShardId id) throws IOException { node(n).remove(id); }
    @Override public void deleteBlob(StorageNodeRef n, UUID blob) throws IOException { node(n).keySet().removeIf(k -> k.blob().equals(blob)); }
    @Override public List<ShardId> check(StorageNodeRef n, List<ShardId> ids) throws IOException { node(n); return ids.stream().filter(i -> !good(n.id(), i)).toList(); }
    @Override public List<ShardId> list(StorageNodeRef n, ShardId after, int limit) throws IOException { var m = node(n); return (after == null ? m : m.tailMap(after, false)).keySet().stream().limit(limit).toList(); }
    @Override public List<ShardId> corrupt(StorageNodeRef n) throws IOException { return node(n).keySet().stream().filter(k -> !good(n.id(), k)).toList(); }
    @Override public Health health(StorageNodeRef n) throws IOException { node(n); return new Health(0, 1L << 30); }
    @Override public String run(StorageNodeRef n, String job) throws IOException { node(n); return "{}"; }
}
