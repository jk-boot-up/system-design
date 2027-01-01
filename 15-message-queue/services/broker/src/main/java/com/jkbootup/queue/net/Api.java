package com.jkbootup.queue.net;

/** The requests of the binary protocol. The number is on the wire: never reuse one. */
public enum Api {
    HELLO(0, false), AUTHENTICATE(1, false),
    METADATA(10, false), CREATE_TOPIC(11, false),
    PRODUCE(20, false), FETCH(21, false), LIST_OFFSETS(22, false),
    GROUP_HEARTBEAT(30, false), LEAVE_GROUP(31, false), COMMIT_OFFSETS(32, false), FETCH_OFFSETS(33, false), DESCRIBE_GROUP(34, false),
    REPLICA_FETCH(40, true), BROKER_HEARTBEAT(41, true), ALTER_ISR(42, true), CONTROLLER_CREATE_TOPIC(43, true);

    public final short number;
    public final boolean clusterOnly;           // needs the secret of the cluster, not the one of the clients

    Api(int number, boolean clusterOnly) {
        this.number = (short) number;
        this.clusterOnly = clusterOnly;
    }

    static Api of(short number) {
        for (Api a : values()) if (a.number == number) return a;
        throw new QueueException(ErrorCode.INVALID_REQUEST, "unknown request " + number);
    }
}
