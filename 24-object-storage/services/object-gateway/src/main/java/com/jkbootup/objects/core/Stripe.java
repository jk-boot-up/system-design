package com.jkbootup.objects.core;

import java.util.UUID;

/**
 * One stripe of a blob as the metadata knows it. {@code nodes[i]} holds shard i; 0 means that the shard could not be written and waits for a repair.
 * {@code crcs[i]} is the CRC-32C taken when the data entered the system: whatever a node or a repair delivers is compared with it.
 */
public record Stripe(UUID blob, int seq, int k, int m, int dataLength, int shardLength, int[] nodes, int[] crcs) {
    public int missing() {
        int n = 0;
        for (int node : nodes) if (node == 0) n++;
        return n;
    }

    /** Bytes of the stripe on the disks of the nodes, without record headers. */
    public long stored() { return (long) (k + m - missing()) * shardLength; }
}
