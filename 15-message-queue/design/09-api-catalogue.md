# 09 Interfaces

## The binary protocol (port 9092, locally 20501 to 20503)

Request: length (4 bytes), number of the request (2), correlation (4), body. Answer: length (4), correlation (4), error (2), body. Answers come in the order of the requests on one connection, so a client may send
the next request before the last is answered. After an error the body is a text that explains it.

A connection starts with `HELLO` (the client's version and the number of the broker it wants, or -1 for any; the answer is a random number) and `AUTHENTICATE` (role and proof). Everything else is refused before that.

| Number | Request | From | Body | Answer |
|---|---|---|---|---|
| 0 | HELLO | all | version, wanted broker | 32 random bytes |
| 1 | AUTHENTICATE | all | role, HMAC-SHA-256 of role and random number | empty |
| 10 | METADATA | client | empty | the view: brokers, topics, leaders, in-sync sets |
| 11 | CREATE_TOPIC | client | name, partitions, replicas, minimum in sync, log settings | empty |
| 20 | PRODUCE | client | acks, timeout, topic, partition, one batch | first offset, was it a duplicate |
| 21 | FETCH | client | longest wait, fewest bytes, most bytes, list of (topic, partition, offset, most bytes) | per partition: error, high watermark, first offset, batches |
| 22 | LIST_OFFSETS | client | topic, partition, time (−1 the end, −2 the beginning) | offset |
| 30 | GROUP_HEARTBEAT | client | group, member, joining, topics, partitions it holds | generation, session, partitions it may read |
| 31 | LEAVE_GROUP | client | group, member | empty |
| 32 | COMMIT_OFFSETS | client | group, member, positions | empty, after they are committed |
| 33 | FETCH_OFFSETS | client | group, partitions | the saved positions |
| 34 | DESCRIBE_GROUP | client | group | members, what they read, positions |
| 40 | REPLICA_FETCH | broker | broker, incarnation, like FETCH, plus epoch and last epoch | like FETCH, plus where the logs part |
| 41 | BROKER_HEARTBEAT | broker | who and where it is, the version of its view, leaving or not | the new view, as soon as there is one |
| 42 | ALTER_ISR | broker | partition, epoch, version, wished set, incarnations | the state that is valid now |
| 43 | CONTROLLER_CREATE_TOPIC | broker | like CREATE_TOPIC | empty |

### Errors

| Error | Repeat? | What it tells the client |
|---|---|---|
| NOT_LEADER, UNKNOWN_PARTITION, STALE_EPOCH | yes, with a new view | you asked the wrong broker |
| NOT_ENOUGH_REPLICAS | yes, later | nothing was stored |
| NOT_ENOUGH_REPLICAS_AFTER_APPEND, REQUEST_TIMED_OUT | yes, the same bytes | stored, but not confirmed: the outcome is open |
| WRONG_NODE | yes, with a new view | another broker lives at this address now: after restarts two of them can have exchanged theirs |
| COORDINATOR_LOADING, CONTROLLER_UNAVAILABLE | yes, later | |
| CORRUPT_BATCH, BATCH_TOO_LARGE, INVALID_REQUEST, NOT_AUTHORIZED, TOPIC_EXISTS | no | the request itself is wrong |
| OUT_OF_ORDER_SEQUENCE | no | a batch of this producer is missing |
| OFFSET_OUT_OF_RANGE | no | deleted, or never existed: choose a new offset |
| UNKNOWN_MEMBER, NOT_OWNER | no | the group went on without you: stop, and join again |

## HTTP (port 8080, locally 20511 to 20513, controller 20510)

For people and monitoring. Messages never pass here. Errors are problem details (RFC 9457).

| Request | Answer |
|---|---|
| `GET /health/live` | the process answers |
| `GET /health/ready` | 503 until the broker has a view of the cluster |
| `GET /metrics` | Prometheus text (brokers only) |
| `GET /api/v1/cluster` | the view this node has |
| `GET /api/v1/partitions` | every replica on this broker: role, epoch, in-sync set, offsets, size |
| `GET /api/v1/partitions/{topic}/{partition}/segments` | its files |
| `GET /api/v1/groups`, `GET /api/v1/groups/{group}` | groups this broker coordinates; 421 when another one does |
| `POST /api/v1/topics` | needs `Authorization: Bearer <token>`; 201, 400, 401, 409 or 503 |

```bash
curl -X POST http://localhost:20511/api/v1/topics -H 'Authorization: Bearer local-admin-token-0123456789' \
     -H 'Content-Type: application/json' -d '{"name":"orders","partitions":6,"replicationFactor":3,"minInSync":2,"retentionMs":86400000}'
```

## The Java client

```java
try (var producer = new Producer("localhost:20501", secret, Producer.Options.DEFAULT)) {
    producer.send("orders", key, value).thenAccept(sent -> log.info("stored at {}", sent.offset()));
}
try (var consumer = new Consumer("localhost:20501", secret, Consumer.Options.group("billing"))) {
    consumer.subscribe("orders");
    while (running) {
        for (var m : consumer.poll(500)) handle(m);
        consumer.commit();                // after the work: a crash repeats, it does not skip
    }
}
```

## The command line

`queue` in the `tools` container: `create`, `topics`, `produce`, `consume`, `group`, `perf`, `trial`. Without arguments it explains itself.
