package com.jkbootup.exchange.ha;

import com.jkbootup.exchange.ops.LatencyHistogram;

/** The numbers of a node in the text format of Prometheus. */
final class Metrics {
    private Metrics() {}

    static String text(ExchangeNode n) {
        StringBuilder b = new StringBuilder(4096);
        gauge(b, "exchange_primary", "1 while this node takes orders", n.role() == ExchangeNode.Role.PRIMARY ? 1 : 0);
        gauge(b, "exchange_epoch", "Leadership number", n.epoch());
        counter(b, "exchange_commands_total", "Commands sequenced or followed", n.lastSeq());
        counter(b, "exchange_commands_committed_total", "Commands whose outcome may be told", n.committed());
        counter(b, "exchange_commands_durable_total", "Commands on this node's disk", n.durable());
        counter(b, "exchange_events_visible_total", "Events published", n.visibleEvents());
        gauge(b, "exchange_standby_in_sync", "1 while the witness says the standby has everything", n.standbyInSync() ? 1 : 0);
        gauge(b, "exchange_standby_connected", "1 while a standby is connected", n.standbyConnected() ? 1 : 0);
        gauge(b, "exchange_waits_for_standby", "1 while results wait for the standby", n.waitsForStandby() ? 1 : 0);
        gauge(b, "exchange_replication_lag_commands", "Durable here but not confirmed by the standby", n.standbyConnected() ? Math.max(0, n.durable() - n.acked()) : 0);
        gauge(b, "exchange_follows_primary", "1 while this standby hears its primary", n.connectedToPrimary() ? 1 : 0);
        gauge(b, "exchange_diverged", "1 when this standby computed something else than its primary", n.diverged() ? 1 : 0);
        gauge(b, "exchange_feeds", "Connected event feeds", n.feedCount());
        gauge(b, "exchange_recovery_milliseconds", "Duration of the last recovery", n.recoveryMillis());
        Pipeline p = n.pipeline();
        if (p != null) {
            gauge(b, "exchange_ring_depth{ring=\"door\"}", null, p.door.depth());
            gauge(b, "exchange_ring_depth{ring=\"journal\"}", null, p.journalQueue());
            gauge(b, "exchange_ring_depth{ring=\"publish\"}", null, p.publishQueue());
            counter(b, "exchange_journal_batches_total", "Forced writes", p.batches.get());
            summary(b, "exchange_matching_seconds", "Sequencing and matching of one command", p.matching);
            summary(b, "exchange_journal_force_seconds", "One forced write", p.force);
            summary(b, "exchange_order_seconds", "Arrival at the door until the outcome was published", p.endToEnd);
        }
        return b.toString();
    }

    private static void gauge(StringBuilder b, String name, String help, long v) {
        if (help != null) b.append("# HELP ").append(name).append(' ').append(help).append("\n# TYPE ").append(name).append(" gauge\n");
        b.append(name).append(' ').append(v).append('\n');
    }

    private static void counter(StringBuilder b, String name, String help, long v) {
        b.append("# HELP ").append(name).append(' ').append(help).append("\n# TYPE ").append(name).append(" counter\n").append(name).append(' ').append(v).append('\n');
    }

    private static void summary(StringBuilder b, String name, String help, LatencyHistogram h) {
        b.append("# HELP ").append(name).append(' ').append(help).append("\n# TYPE ").append(name).append(" summary\n");
        for (double q : new double[]{0.5, 0.95, 0.99, 0.999}) {
            b.append(name).append("{quantile=\"").append(q).append("\"} ").append(h.quantile(q) / 1e9).append('\n');
        }
        b.append(name).append("_count ").append(h.count()).append('\n');
        b.append(name.replace("_seconds", "_max_seconds")).append(' ').append(h.max() / 1e9).append('\n');
    }
}
