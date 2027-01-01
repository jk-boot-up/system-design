package com.jkbootup.queue.log;

/**
 * How one partition is kept.
 *
 * @param segmentBytes   a new segment starts when the active one would grow past this; also the most that a restart has to scan
 * @param segmentMs      a quiet partition also gets a new segment after this time, otherwise its old data could never be deleted
 * @param retentionMs    closed segments whose newest message is older are deleted; -1 keeps them
 * @param retentionBytes closed segments are deleted while the partition is larger; -1 is no limit
 * @param indexInterval  one index entry for about this many bytes of log
 * @param compact        keep the newest message of every key instead of deleting by age
 */
public record LogConfig(int segmentBytes, long segmentMs, long retentionMs, long retentionBytes, int indexInterval, boolean compact) {
    public static final LogConfig DEFAULT = new LogConfig(64 << 20, 3_600_000, 7L * 24 * 3_600_000, -1, 4096, false);

    public LogConfig {
        if (segmentBytes < 1024) throw new IllegalArgumentException("segmentBytes must be at least 1024");
        if (indexInterval < 1) throw new IllegalArgumentException("indexInterval must be positive");
    }

    public LogConfig withSegmentBytes(int bytes) { return new LogConfig(bytes, segmentMs, retentionMs, retentionBytes, indexInterval, compact); }
    public LogConfig withRetention(long ms, long bytes) { return new LogConfig(segmentBytes, segmentMs, ms, bytes, indexInterval, compact); }
    public LogConfig compacted() { return new LogConfig(segmentBytes, segmentMs, -1, -1, indexInterval, true); }
}
