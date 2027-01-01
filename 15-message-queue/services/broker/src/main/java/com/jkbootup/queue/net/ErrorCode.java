package com.jkbootup.queue.net;

/** Every way a request can be refused. "Retry" tells the client to look up the leader again, wait a little and send the same bytes once more. */
public enum ErrorCode {
    NONE(false),
    NOT_LEADER(true),                           // this broker does not lead the partition (any more)
    UNKNOWN_PARTITION(true),                    // may be a topic whose creation has not arrived here yet
    STALE_EPOCH(true),                          // the sender knows an older or newer leadership
    NOT_ENOUGH_REPLICAS(true),                  // refused before the append: too few in-sync replicas
    NOT_ENOUGH_REPLICAS_AFTER_APPEND(true),     // appended, but the in-sync set shrank below the minimum while waiting
    REQUEST_TIMED_OUT(true),                    // appended, but not confirmed in time: the outcome is unknown
    COORDINATOR_LOADING(true),
    CONTROLLER_UNAVAILABLE(true),
    CORRUPT_BATCH(false),
    BATCH_TOO_LARGE(false),
    OUT_OF_ORDER_SEQUENCE(false),
    OFFSET_OUT_OF_RANGE(false),
    UNKNOWN_MEMBER(false),                      // expired or never joined: the member must give up its partitions and join again
    NOT_OWNER(false),                           // a commit for a partition that now belongs to somebody else
    TOPIC_EXISTS(false),
    INVALID_REQUEST(false),
    NOT_AUTHORIZED(false),
    INTERNAL(false),
    WRONG_NODE(true);                           // the caller wanted another broker: after restarts two of them can have exchanged their addresses

    public final boolean retriable;

    ErrorCode(boolean retriable) {
        this.retriable = retriable;
    }
}
