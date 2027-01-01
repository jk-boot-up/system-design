# Events

There is no message broker. The page log *is* the stream of events, and each leaf is a consumer that keeps its own position.

| Event | Where | Key | Order | Consumer |
|---|---|---|---|---|
| Page written | row of `page` with a new `sequence` | `page_id` | total order within a shard | both copies of the shard |
| Page deleted | the same, `deleted = true`, texts empty | `page_id` | the same | the same |
| Ranks ready | new row in `rank_run`, written last in its transaction | `version` | increasing | all leaves, asked every 10 s |

**Delivery.** A leaf reads, applies and later commits its position together with the index. After a crash it reads some changes again; `ShardIndex` ignores numbers it has seen, so the effect is that of
exactly one delivery.

**Compaction.** Between two readings a page may change five times. The leaf sees only the last state. That is correct for an index and saves four fifths of the work; it would be wrong for a system
that has to count changes.

**When to use Kafka instead.** When several kinds of consumers need the pages (index, archive, spam detection), or when a shard has to take more than some hundred changes a second: the row lock of the
counter orders the writers of a shard one after the other. A compacted topic with one partition per shard has the same semantics; the code of the leaf would change only in `PageLog.after`.
