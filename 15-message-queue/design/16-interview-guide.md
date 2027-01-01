# 16 Interview guide: design a distributed message queue

## Questions to ask first

| Question | Why it changes the design | Assumed here |
|---|---|---|
| Is it a stream of events or a list of tasks? | A stream is read by many and kept; tasks are done once and forgotten | events |
| How many messages per second, how large, how large is the peak? | batches, partitions, disks | 46,000/s on average, 185,000/s at the peak, 600 bytes |
| How long are they kept? | decides the disks, and with them the number of machines | 7 days |
| Which order is needed? | total order means one partition and no scaling | per key |
| What is worse, a message twice, late or never? | acks, copies, when positions are saved | never is worst |
| How many independent readers? | outgoing traffic | 4 groups |
| One data centre or several? | round trips inside the commit path | three zones of one region |

Say the most important sentence early: *"I will assume at-least-once delivery with order per key, and show how a consumer gets the effect of exactly once."*

## A plan for 45 minutes

| Minutes | Topic | On the board at the end |
|---|---|---|
| 0–5 | questions, promises | the table above |
| 5–10 | estimate | 111 MB/s in, 50 TB, about 6 brokers, 48 partitions |
| 10–18 | topic, partition, offset, group; produce and consume | the picture from [the high-level design](01-high-level-design.md) |
| 18–25 | the log on disk | segments, sparse index, batch |
| 25–35 | replication: in-sync set, high watermark, leader change | the table of offsets, step by step |
| 35–41 | one of: rebalancing, retries without doubles, the frozen leader | |
| 41–45 | what breaks at ten times the load, what I would measure | |

Leave out the client API and the admin interface unless asked.

## The estimate, spoken

"A hundred million users, forty events a day: four billion a day. A day has 86,400 seconds, so about 46,000 per second. Peaks are four times higher: 185,000. At 600 bytes that is 111 megabytes per second at the peak and 2.4 terabytes per day. Seven days
and three copies: 50 terabytes. Compressed three to one, 17. With 4 terabytes per broker, filled to 70 percent, six brokers. The disk decides, not the processor." The full arithmetic is in [capacity](14-capacity-and-performance.md).

## The trade-off in the middle

Everything interesting comes from one question: **when do you tell the producer that the message is safe?**

| Answer after | Time | Lost when |
|---|---|---|
| nothing (`acks=0`) | none | anything goes wrong |
| the leader has it (`acks=1`) | one round trip | the leader dies before the followers have copied it |
| all in-sync copies have it (`acks=all`) | two round trips | all of them are lost |
| all in-sync copies have it *on disk* | two round trips and a flush | all disks are lost |

And its sister question: **what do you do when a copy is slow or missing?** Wait for it, and one bad disk stops everybody. Go on without it, and "all copies" quietly becomes "one copy". The in-sync set is the first half of the answer, the minimum size of the
set the second.

## Deep dives

**Why is a disk fast enough?** Because the log only appends. The kernel collects the writes, and the disk head or the flash controller gets large sequential blocks. Readers at the end get their data from the page cache. The broker keeps no cache of its own: it would hold the same bytes a
second time, inside a garbage-collected heap.

**What exactly is zero-copy?** Normally a read copies from the page cache into the program and a write copies from the program into the socket. With `sendfile` the kernel takes the pages directly. It only works because the bytes on disk are the bytes on the wire, so the format of the
batch and the speed of the broker are one decision. It ends with TLS in the process, because encryption must touch every byte. Measured here, it made much less difference than one would think; see [capacity](14-capacity-and-performance.md).

**How does a follower catch up?** Like a consumer, with an offset. The difference: it may read above the high watermark, and its question counts as a confirmation.

**Why does the leader wait for both sets during a change?** The controller may already have accepted the smaller set, or may never hear of it. Until the leader knows, a new leader could come from either. Only a message on all members of both is safe in both cases.

**What if a broker restarts so quickly that nobody notices?** After a power cut its last messages may be gone from the page cache, although the in-sync set says it has them. Each start therefore has a random number. A heartbeat with a new number counts as a death, and the broker leaves all sets
until it has caught up.

**How do you find offset 300,123?** The name of the file, a binary search in a small index, a scan of a few kilobytes.

**How do consumers share partitions?** A coordinator assigns. The old way stops everybody at every change. Here only the partitions that move stop, for about two heartbeats.

**Why pull and not push?** The consumer knows how fast it is. With push the broker has to guess, or keep a window for each consumer. A pull that waits at the broker until there is something is just as quick.

## Follow-up questions

| Question | Answer |
|---|---|
| Can I get exactly once? | Inside the queue: no doubles from retries. For the effect: store the offset in the same transaction as the result, and start from there after a crash. Or make the work repeatable by event id |
| One customer sends half of all messages. | Its partition is the limit. If its order matters, nothing but a faster consumer helps. If not, add a few random bits to the key |
| Can we add partitions later? | Yes, but keys move, and the order of a key breaks at the moment of the change. Plan for the peak in two years, or move to a new topic |
| Why not more partitions from the start? | Each costs files, index memory, elections and smaller batches |
| What happens when a consumer is too slow for ever? | Its lag reaches the retention time and it loses messages. The alert must come from the lag divided by the speed |
| How do you delay a message by an hour? | Not in a log. One topic per delay with a consumer that waits works; a scheduler is the honest tool |
| How would you handle a message that always fails? | The consumer writes it to another topic and goes on. If order per key matters, all later messages of that key must follow it |
| How do you go to two regions? | Not with one cluster: each commit would take a round trip across the ocean. One cluster per region and a copier between them; decide which one owns which key |
| Why not Raft for every partition? | With three copies Raft survives one failure, the in-sync set two. It needs an outside decision maker in return. For the controller itself Raft is the right choice |
| How do you test all this? | Rules as pure functions under random histories, a cluster in one process whose brokers are killed, real processes that are killed and frozen, and a program that counts what was lost |

## Mistakes that cost points

- Drawing one box called "Kafka" and connecting arrows to it.
- Promising exactly once without saying where the offset is stored.
- "Replicated three times" without saying when the producer gets its answer.
- Sorting out rebalancing with "ZooKeeper does it".
- Choosing the number of partitions before knowing how fast one consumer is.
- Forgetting that a leader can come back. Every design with a leader needs a number that tells the old one from the new one.
- A load balancer in front of the brokers.
