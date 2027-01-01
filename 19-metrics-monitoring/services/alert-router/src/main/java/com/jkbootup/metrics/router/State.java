package com.jkbootup.metrics.router;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** Everything the router must remember across a restart. Plain fields, because it is written to disk as one JSON document. */
public final class State {
    public Map<String, Alert> alerts = new TreeMap<>();
    public Map<String, Group> groups = new TreeMap<>();
    public Map<String, Silence> silences = new TreeMap<>();

    public static final class Alert {
        public TreeMap<String, String> labels;
        public Map<String, String> annotations;
        public long startsAt;
        /** Per sender: until when it vouches for the alert. The alert is over when the last of these times has passed. */
        public Map<String, Long> endsAt = new HashMap<>();
        public String group;

        long end() {
            return endsAt.values().stream().mapToLong(Long::longValue).max().orElse(0);
        }

        boolean firing(long now) {
            return end() > now;
        }
    }

    public static final class Group {
        public TreeMap<String, String> labels;
        public String receiver;
        public long createdAt;
        public long notifiedAt;
        /** The alerts that the last delivered message called firing. Compared with the present to decide whether there is news. */
        public TreeSet<String> notifiedFiring = new TreeSet<>();
        /** Numbers the messages. It moves on only when one was delivered, so every retry of the same text carries the same key. */
        public long sequence = 1;
        public int failures;
        public long retryAt;
    }

    public record Silence(String id, Map<String, String> match, long until, String by, String reason) {
    }
}
