# ADR 0005: Wait for all replicas, but not longer than 100 ms; keep web clicks on the disk

## Context

When the collector says yes, the click must survive the loss of a machine. But the person behind a web click waits for a page and not for our log. And their browser asks only once: if we lose the click, nobody will send it again.

## Options

| Option | A click is lost when | The person waits |
|---|---|---|
| Answer at once, write later | the collector dies within the next milliseconds, or Kafka is away longer than the buffer lasts | 0 ms |
| `acks=1`, wait | the leader dies before a follower has the record | one network trip |
| `acks=all`, wait for ever | never, but nobody gets to the shop while Kafka is away | up to for ever |
| `acks=all`, wait at most 100 ms, then keep it on the disk | the collector dies while Kafka is slow or away and the click is still in memory | at most 100 ms |
| Write every click to the local disk first, then to Kafka | the disk dies | one disk flush, and clicks wait on a machine that may not come back |

## Decision

`acks=all` with an idempotent producer. For a web click the collector waits for at most 100 ms and then sends the person on. If Kafka does not take the click within 5 seconds, it goes to a file on a volume that outlives the pod, forced to the disk. Every 2 seconds the collector tries to empty the file.

An app or partner has its own buffer. It gets `503` and sends the group again. It is told the truth, not a half-truth.

## Consequences

- There is one honest gap: a collector that dies while Kafka is away loses the web clicks of the last 5 seconds. A shorter delivery timeout makes it smaller but moves clicks to the disk at every hiccup.
- The collector has state, so it is a StatefulSet and its volumes must not be deleted while `clicks_waiting_on_disk` is not zero.
- Sending again creates copies, and not only after a crash. When Kafka *hangs*, a request can already lie in its socket: the collector gives up after 5 seconds and keeps the click on the disk, then Kafka wakes up and writes the request too. In a container test with 20 clicks, 3 of the first 20 records in the log were such copies. They are harmless, because the impression id is the idempotency key.
- 5 ms of `linger` make batches larger. In the load test a group of 100 clicks was answered in 13 ms at the median and 36 ms for 95 of 100 groups at 5,000 clicks a second.

## When to choose differently

If clicks are not money (views of a page, for a chart), answer at once and forget the file. If law or contract forbids any loss, write to the local disk *before* the answer, always, and pay a flush for each group of requests. If there is a second Kafka cluster near, write there and leave out the file.
