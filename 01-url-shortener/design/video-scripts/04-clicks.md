# 4. Clicks without slowing redirects

Length: about 7 minutes (about 850 words). Checked against: [ADR 0005](../adr/0005-click-events-async.md), [ADR 0007](../adr/0007-click-aggregates-in-postgresql.md), code `redirect/clicks/AsyncClickSink.java`, click-analytics `ClickConsumer.java`, `ClickAggregator.java`, `ClickRepository.java`, [10 event catalogue](../10-event-catalogue.md), [13 observability](../13-observability-and-slos.md).
Acronyms spelled out: Kafka (not an acronym), SQL, JSON (JavaScript Object Notation), UTC (Coordinated Universal Time), IP (Internet Protocol).

## Scene 1: Opening (15 s)
**On screen:** title "Clicks without slowing redirects".
**Narration:** This video is presented by Jayasekhar Konduru. Everyone wants click counts. But counting must never make a redirect slower, or less available. Here is how the system keeps the two apart.

## Scene 2: The event (60 s)
**On screen:** THE EVENT (example values): `{"key":"g8F2mtn","ts":1765000000000,"client":"browser"}`. Note: no address, no country, no user id.
**Narration:** One click is a tiny J S O N message. It has the key, the time in milliseconds, and a coarse client class: browser, bot, or other. [pause] It has no I P address, no country, and no user identity. The less we collect, the less we can leak.

## Scene 3: Step one, after the answer (80 s)
**On screen:** timeline: response written → `record(key, userAgent)` → `queue.offer()` returns at once. Queue box labelled "bounded".
**Narration:** The click is recorded only after the redirect has been written. The redirect thread puts the event into a bounded queue in memory. It uses offer, which never waits. If the queue is full, the click is dropped, and a counter called dropped queue full goes up. [pause] The redirect has already gone. So a slow queue cannot slow a visitor.

## Scene 4: Step two, a background thread (70 s)
**On screen:** drain thread `click-drain` → Kafka topic `url-shortener.clicks`, 6 partitions, keyed by link key, `acks=1`. Counters: `sent`, `dropped_send_failed`.
**Narration:** One background thread takes events from the queue and sends them to Kafka, on the clicks topic. The topic has six partitions, and the key is the link key, so all clicks of one link stay in order. The send waits for one acknowledgement only. If Kafka is slow or down, the click is dropped and counted. [pause] This is a choice. We accept losing a few clicks, so that redirects never depend on Kafka.

## Scene 5: Step three, fold the batch (110 s)
**On screen:** INPUT: a batch of 1,000 events for a few links. Box FOLD: group by (key, UTC day) → a handful of counts, e.g. (g8F2mtn, one UTC day) → 640 (example count). RESULT: SQL `INSERT INTO clicks_daily … ON CONFLICT (key, day) DO UPDATE SET clicks = clicks_daily.clicks + EXCLUDED.clicks`.
**Narration:** click-analytics reads Kafka in batches. Here is the input: a batch of a thousand events. [pause] First it folds them. All clicks of the same link on the same U T C day are added into one number. A thousand events become a handful of counts. [pause] Here is the result. Each count is one S Q L statement. Insert a row for the link and day. If the row already exists, add the new count to the old one. A few rows, instead of a thousand writes.

## Scene 6: At least once (80 s)
**On screen:** order of steps: store the batch → commit the Kafka offset. A crash between the two is marked; arrow back to "batch read again; counted twice".
**Narration:** When is the batch marked as done? Only after it is stored. If the service crashes between storing and marking, the same batch is read again, and counted twice. So counts can be slightly too high, never too low from this cause. [pause] For a statistics number this is fine. For money it would not be. A malformed event is skipped and counted, and never blocks the stream.

## Scene 7: Reading the count (50 s)
**On screen:** `GET /api/v1/links/{key}/stats` on port 19082 → `{"total":4, …}` with daily rows.
**Narration:** The stats are read through the click-analytics service, which owns its own database. The end to end test opens a link four times in total, and waits until the total reads four.

## Scene 8: When to use something bigger (50 s)
**On screen:** ADR 0007 summary: "4,000 events a second → one PostgreSQL node is enough. Per-click analysis or ten times the volume → add ClickHouse as a second consumer."
**Narration:** Why not a column store like ClickHouse? At four thousand events a second, one PostgreSQL node handles the folded writes easily. Another system would add cost and no gain. If we need per click questions, or ten times the volume, we add a second consumer on the same topic. The topic and the message do not change.

## Scene 9: Closing (20 s)
**Narration:** Redirects never wait for clicks. Clicks are cheap, late, and slightly lossy, by design. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
