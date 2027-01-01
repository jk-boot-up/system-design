package com.jkbootup.objects.nodes;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

/** What the gateway asks of a storage node. An interface, so that tests can take nodes away and damage shards at will. */
public interface ShardStore {
    record ShardId(UUID blob, int stripe, int index) {
        public static ShardId parse(String s) {
            String[] p = s.split("/");
            return new ShardId(UUID.fromString(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
        }
        @Override public String toString() { return blob + "/" + stripe + "/" + index; }
    }

    record Health(long used, long capacity) {}

    /** The node answered: the shard is not there, or its checksum does not match. Other {@link IOException}s mean that the node did not answer. */
    final class ShardGone extends IOException {
        public final boolean corrupt;
        public ShardGone(String message, boolean corrupt) { super(message); this.corrupt = corrupt; }
    }

    void put(StorageNodeRef node, ShardId id, byte[] data, int offset, int length, int crc, boolean replace) throws IOException;

    byte[] get(StorageNodeRef node, ShardId id) throws IOException;

    void delete(StorageNodeRef node, ShardId id) throws IOException;

    void deleteBlob(StorageNodeRef node, UUID blob) throws IOException;

    /** Which of these shards are missing or damaged? */
    List<ShardId> check(StorageNodeRef node, List<ShardId> ids) throws IOException;

    List<ShardId> list(StorageNodeRef node, ShardId after, int limit) throws IOException;

    List<ShardId> corrupt(StorageNodeRef node) throws IOException;

    Health health(StorageNodeRef node) throws IOException;

    /** Runs {@code scrub} or {@code compact} now and returns the node's own report. */
    String run(StorageNodeRef node, String job) throws IOException;

    record StorageNodeRef(int id, String url) {}
}
