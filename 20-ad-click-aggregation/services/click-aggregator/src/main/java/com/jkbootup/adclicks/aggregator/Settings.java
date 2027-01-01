package com.jkbootup.adclicks.aggregator;

import com.jkbootup.adclicks.aggregator.core.Rules;
import java.util.Map;
import java.util.Properties;

/** All settings, read once from the environment. */
public record Settings(String bootstrap, String dbUrl, String dbUser, String dbPassword, String workerName, int partitions, int port, Rules rules,
                       long watermarkDelayMs, long quietMs, long flushMs, int flushRows, double clicksPerPartition, long splitLeadMs) {
    public static final String RAW = "clicks.raw", SPLITS = "ad-splits", GROUP = "click-aggregator";

    public static Settings from(Map<String, String> env) {
        Rules d = Rules.DEFAULT;
        Rules rules = new Rules(number(env, "IMPRESSION_TTL_MS", d.impressionTtlMs()), number(env, "FASTEST_HUMAN_MS", d.fastestHumanMs()),
                (int) number(env, "CLICKS_PER_DEVICE", d.clicksPerDevice()), (int) number(env, "CLICKS_PER_ADDRESS", d.clicksPerAddress()),
                (int) number(env, "DUPLICATE_HORIZON_MIN", d.duplicateHorizonMin()));
        long delay = number(env, "WATERMARK_DELAY_MS", 30_000);
        return new Settings(env.getOrDefault("KAFKA_BOOTSTRAP", "localhost:21092"), env.getOrDefault("DB_URL", "jdbc:postgresql://localhost:21032/clicks"),
                env.getOrDefault("DB_USER", "clicks"), env.getOrDefault("DB_PASSWORD", "clicks"),
                env.getOrDefault("WORKER_NAME", env.getOrDefault("HOSTNAME", "local")), (int) number(env, "RAW_PARTITIONS", 8), (int) number(env, "PORT", 8080),
                rules.checkedFor(delay), delay, number(env, "QUIET_MS", 5_000), number(env, "FLUSH_MS", 1_000), (int) number(env, "FLUSH_ROWS", 50_000),
                number(env, "CLICKS_PER_PARTITION", 1_000), number(env, "SPLIT_LEAD_MS", 10_000));
    }

    private static long number(Map<String, String> env, String name, long otherwise) {
        String v = env.get(name);
        if (v == null || v.isBlank()) return otherwise;
        try {
            return Long.parseLong(v.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " must be a whole number, not '" + v + "'");
        }
    }

    public Properties consumer(String clientId) {
        Properties p = new Properties();
        p.put("bootstrap.servers", bootstrap);
        p.put("client.id", clientId);
        p.put("enable.auto.commit", "false");          // the place in the log is kept in PostgreSQL, with the counts
        p.put("auto.offset.reset", "none");            // a gap in the log must be seen by a person, not jumped over
        p.put("isolation.level", "read_committed");
        p.put("default.api.timeout.ms", "15000");
        return p;
    }
}
