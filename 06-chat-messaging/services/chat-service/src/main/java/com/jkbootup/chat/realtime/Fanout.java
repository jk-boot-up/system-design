package com.jkbootup.chat.realtime;

/**
 * Moves a payload to every node that has a connection for a user. A node subscribes to a user's channel when that user connects to it
 * and unsubscribes when the last local connection closes, so the cost of a message is proportional to its recipients, not to the cluster.
 */
public interface Fanout {
    void publish(String userId, String payload);

    void subscribe(String userId);

    void unsubscribe(String userId);
}
