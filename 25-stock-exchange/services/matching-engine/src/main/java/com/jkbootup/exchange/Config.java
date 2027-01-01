package com.jkbootup.exchange;

import com.jkbootup.exchange.core.Rules;

import java.nio.file.Path;
import java.util.function.LongSupplier;

/**
 * @param standbyTimeoutMs how long the primary waits for a confirmation before it asks to go on alone
 * @param suspectAfterMs   how long a silent primary is tolerated before the standby asks to take over. It is longer than {@code standbyTimeoutMs}, so when only
 *                         the line between them breaks, the healthy primary normally keeps its place
 * @param snapshotEvery    commands between two snapshots of the standby
 */
public record Config(String nodeId, Path dataDir, int orderPort, int replicationPort, String peerHost, int peerReplicationPort, String secret, Rules rules,
                     long standbyTimeoutMs, long suspectAfterMs, long snapshotEvery, boolean spin, LongSupplier nanosSinceEpoch) {

    /** Wall-clock time without an object for each call: read once, then moved on by the monotonic clock. */
    public static LongSupplier systemClock() {
        long wall = System.currentTimeMillis() * 1_000_000, mono = System.nanoTime();
        return () -> wall + (System.nanoTime() - mono);
    }

    static Config fromEnvironment() {
        return new Config(env("NODE_ID", "engine-a"), Path.of(env("DATA_DIR", "/data")), Integer.parseInt(env("ORDER_PORT", "9000")),
                Integer.parseInt(env("REPLICATION_PORT", "9001")), env("PEER_HOST", "localhost"), Integer.parseInt(env("PEER_REPLICATION_PORT", "9001")),
                requiredSecret(), Rules.STANDARD, 1_000, 1_500, Long.parseLong(env("SNAPSHOT_EVERY", "250000")), "spin".equals(env("IDLE", "backoff")), systemClock());
    }

    private static String requiredSecret() {
        String s = env("EXCHANGE_SECRET", "");
        if (s.length() < 32) throw new IllegalArgumentException("EXCHANGE_SECRET must have at least 32 characters");
        return s;
    }

    static String env(String name, String otherwise) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? otherwise : v;
    }
}
