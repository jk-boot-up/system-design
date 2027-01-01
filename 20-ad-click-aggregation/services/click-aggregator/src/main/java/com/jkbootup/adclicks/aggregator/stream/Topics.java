package com.jkbootup.adclicks.aggregator.stream;

import com.jkbootup.adclicks.aggregator.Settings;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.errors.TopicExistsException;

/** Creates the topics when they are missing. The number of partitions must never change later: it decides where an ad lives. */
public final class Topics {
    private Topics() {}

    public static void ensure(Settings s, short replicas) throws InterruptedException, ExecutionException {
        Properties p = new Properties();
        p.put("bootstrap.servers", s.bootstrap());
        String inSync = String.valueOf(Math.max(1, replicas - 1));
        try (Admin admin = Admin.create(p)) {
            create(admin, new NewTopic(Settings.RAW, s.partitions(), replicas).configs(Map.of(
                    "retention.ms", String.valueOf(7L * 24 * 3600 * 1000), "min.insync.replicas", inSync, "message.timestamp.type", "CreateTime")));
            create(admin, new NewTopic(Settings.SPLITS, 1, replicas).configs(Map.of("cleanup.policy", "compact", "min.insync.replicas", inSync)));
            int actual = admin.describeTopics(List.of(Settings.RAW)).allTopicNames().get().get(Settings.RAW).partitions().size();
            if (actual != s.partitions()) {
                throw new IllegalStateException(Settings.RAW + " has " + actual + " partitions, but RAW_PARTITIONS is " + s.partitions());
            }
        }
    }

    private static void create(Admin admin, NewTopic topic) throws InterruptedException, ExecutionException {
        try {
            admin.createTopics(List.of(topic)).all().get();
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof TopicExistsException)) throw e;
        }
    }
}
