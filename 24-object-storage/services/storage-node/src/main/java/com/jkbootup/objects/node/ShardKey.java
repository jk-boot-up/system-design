package com.jkbootup.objects.node;

import java.util.UUID;

/**
 * Names one shard: shard {@code index} of stripe {@code stripe} of blob {@code blob}. The order groups all shards of a blob together, so
 * "delete the blob" is one range of the index. A key is written once and never changes its content; only a repair may write it again.
 */
record ShardKey(UUID blob, int stripe, int index) implements Comparable<ShardKey> {

    static ShardKey parse(String text) {
        String[] p = text.split("/");
        if (p.length != 3) throw new IllegalArgumentException("a shard is named blob/stripe/index");
        ShardKey k = new ShardKey(UUID.fromString(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
        if (k.stripe < 0 || k.index < 0 || k.index > 255) throw new IllegalArgumentException("stripe or index out of range");
        return k;
    }

    static ShardKey lowest(UUID blob) { return new ShardKey(blob, 0, 0); }

    static ShardKey highest(UUID blob) { return new ShardKey(blob, Integer.MAX_VALUE, 255); }

    @Override
    public int compareTo(ShardKey o) {
        int c = blob.compareTo(o.blob);
        if (c == 0) c = Integer.compare(stripe, o.stripe);
        return c != 0 ? c : Integer.compare(index, o.index);
    }

    @Override
    public String toString() { return blob + "/" + stripe + "/" + index; }
}
