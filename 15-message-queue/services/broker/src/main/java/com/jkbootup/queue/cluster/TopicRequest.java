package com.jkbootup.queue.cluster;

import com.jkbootup.queue.log.LogConfig;
import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.QueueException;
import java.util.regex.Pattern;

/** A wish for a new topic, checked before anything is written. */
public record TopicRequest(String name, int partitions, int replicationFactor, int minInSync, LogConfig config) {
    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9._-]{1,100}");       // also a directory name, so no slashes and no "."

    public TopicRequest checked() {
        if (name == null || !NAME.matcher(name).matches() || name.chars().allMatch(c -> c == '.')) throw invalid("a topic name has 1 to 100 letters, digits, dots, dashes or underscores");
        if (partitions < 1 || partitions > 256) throw invalid("partitions must be 1 to 256");
        if (replicationFactor < 1 || replicationFactor > 7) throw invalid("the replication factor must be 1 to 7");
        if (minInSync < 1 || minInSync > replicationFactor) throw invalid("minInSync must be 1 to the replication factor");
        return this;
    }

    private static QueueException invalid(String why) {
        return new QueueException(ErrorCode.INVALID_REQUEST, why);
    }
}
