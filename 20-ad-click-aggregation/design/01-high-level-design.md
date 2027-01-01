# 01 High-level design

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/high-level-design--high-level-design.dark.svg">
  <img alt="High-level design diagram" src="diagrams/high-level-design--high-level-design.light.svg">
</picture>

## The idea in five sentences

1. **Write down first, decide later.** The collector checks only the signature and appends the click to a log. All rules run behind the log, so they can be run again.
2. **Count by the time it happened.** Clicks are added to minutes of event time. A watermark says when a minute is probably complete.
3. **One transaction holds the counts and the position in the log.** Whoever continues after a crash starts at exactly the first record that is not counted.
4. **Memory is rebuilt, not saved.** To find copies, a worker has to know the ids of the last minutes. After a crash it reads these minutes of the log again.
5. **Correct beside, not on top.** A replay writes new rows and then switches the readers over. Old numbers stay where they were.

## The parts

**click-collector** (Spring Boot). Checks the HMAC signature of the link, replaces address and device with pseudonyms, picks the partition, writes to Kafka with `acks=all`, and answers. It has no opinion about fraud. While Kafka is away, web clicks go to its disk,
and apps are asked to try again. Any number of copies can run.

**Kafka, topic `clicks.raw`.** The source of truth, kept for 7 days. An ad has a home partition, so one worker sees all its clicks and can find copies and repeat clickers without asking others.

**click-aggregator** (plain Java). Each worker owns some partitions. For each it keeps the difference since the last checkpoint, the ids of the last 14 minutes, counts per device and address for the current minute, and a count-min sketch. Once a second it writes the difference to
PostgreSQL.

**PostgreSQL.** Counts per ad, minute and partition; rejected clicks by reason; the position of each partition with an epoch that keeps out old owners.

**replay.** The same image with other arguments. It counts a closed range again, sees all partitions at once, accepts late clicks, and publishes the result if the change is plausible.

**report-api** (Spring Boot). Reads through two views that know whether the stream or a replay is in force. It says for each minute whether it is final, and refuses a bill for minutes that are not.

## Stream and batch, but only one set of rules

Two classic shapes exist for this problem. One runs a fast, inexact stream beside a slow, exact batch, with two programs. The other has only a stream, and corrects by running the stream again. This design is close to the second: the rules exist once, in the class `Adjudicator`, and stream and
replay both call it. The replay adds what only a look back can offer: no click is late, and a device can be judged by all its clicks. [ADR 0001](adr/0001-own-worker-instead-of-a-framework.md) and [ADR 0006](adr/0006-replay-with-the-same-rules.md) give the reasons.

## What is guaranteed, and by what

| Guarantee | Mechanism |
|---|---|
| A record is counted exactly once | position and counts in one transaction, conditional on epoch and old position |
| An impression is billed at most once | its id is remembered for longer than it can be billed; all copies reach the same partition |
| The verdict does not depend on crashes | every rule is a function of the last 16 minutes of the log |
| A final minute never changes silently | later clicks are LATE; only a replay with a number changes the bill |
| One bad device cannot disturb time | event time is cut back to the time of receipt |
| A quiet partition does not stop time | the broker confirms the end of the log, then the watermark follows the clock |

"Exactly once" is about the effect, not about delivery. The same record is delivered again after each crash. It is only *counted* once.

## Where it bends

- **The slowest partition decides when a minute is final.** One hanging worker delays all bills. Live numbers of other ads are not affected.
- **The limit per address is per partition.** For an ad that is split over 4 partitions, an address could get 4 × 60 clicks billed in the stream. The replay counts over all partitions and corrects it.
- **PostgreSQL has one primary.** It receives a few thousand rows a second at the size of a billion clicks a day, which is well within its means; ten times more needs a second one or another kind of database ([capacity](14-capacity-and-performance.md)).
- **Kafka holds the only copy of the raw clicks.** After 7 days a bill cannot be recounted. In production the log is also copied to object storage; that part is not built here.

## Technology

| Need | Choice | Because |
|---|---|---|
| A log that can be read again | Kafka | replay by time, order within a partition, one owner for each partition |
| Counts and positions in one transaction | PostgreSQL | the transaction is the whole trick; no other store has to take part |
| Stream program | own worker, plain Java | the brief of this folder is to show how it works; when to take Flink or Kafka Streams is in ADR 0001 |
| Web services | Spring Boot with virtual threads | ordinary HTTP work: validation, problem documents, health, metrics |
