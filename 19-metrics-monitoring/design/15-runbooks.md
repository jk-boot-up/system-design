# 15 Runbooks

Addresses are those of the local stack. In a cluster use a port forward to the pod, not the service, so that you know which copy you are talking to.

## The page says a target is down

1. Read the reason: `curl -s http://127.0.0.1:20900/api/v1/targets`, field `error`.
2. `no complete answer within …`: the target is slow or gone. Open its `/metrics` from the pod of the metrics server.
3. `more than the limit of … samples`: the target is healthy but exposes too much. Go to the next section.
4. `line 17: …`: its text is broken. The line number is right; tell the team.
5. Does the twin say the same? If not, the problem is the network between this server and the target.

## Too many series

Signs: `SeriesNearLimit`, memory grows, new graphs stay empty.

1. `curl -s http://127.0.0.1:20900/api/v1/status/cardinality`. Look for a metric or a label that does not belong at the top.
2. Which target? `topk(5, scrape_samples_scraped)`.
3. Set `sampleLimit` for that job below its present number and restart one server, then the other. The target now counts as down, the store is safe.
4. The team removes the label. The old series leave the memory when their hours move into a block, after up to three hours.
5. Do not raise `maxSeries` first. The memory for it must be there: about 2 600 bytes a series with three hours of samples.

## A query is slow or refused

- `422`: too many samples; the message names the limit (20 million, or a quarter of the heap). Ask for fewer series, a shorter time, or a larger step; from a step of 5 minutes on coarse blocks are used.
- `503`: four queries run already. Look for a dashboard that refreshes every second.
- The same costly query on many screens: make it a recording rule.

## The disk is nearly full

1. Which part? `curl -s http://127.0.0.1:20900/api/v1/status/store`.
2. The log is large: maintenance fails. Look for `background_task_failed`. The usual reason is that there is no room to write the next block.
3. Set `retentionBytes` lower and restart. The oldest raw blocks go at the next maintenance; coarse blocks stay.
4. In an emergency a folder of an old block may be deleted by hand **while the server is stopped**. Take the oldest `raw-…`. Never touch `wal`.

When the disk is completely full, scrapes are refused as a whole and nothing half-written stays in the log.

## A server does not start

| Message | Meaning | Do |
|---|---|---|
| `unknown setting …`, `two alert rules are called …` | mistake in the configuration | repair it; the other server still runs with the old one |
| `the index fails its checksum` | a block is damaged | move that folder away, start, and take a copy of the same block from the twin if its hours matter |
| `store_open` with `dropped_bytes` above 0 | the log was cut at a torn record | normal after a power cut; after an ordinary restart look at the disk |

## Graphs fail with "Damaged block"

One chunk no longer has the bytes that were written. The answer is refused on purpose. Use the twin. Then stop the server, remove the block that is named, copy the folder of the same name from the twin, start. If the names differ because the twin merged at another moment, leave the gap.

## Alerts do not arrive

1. Is it firing? `curl -s http://127.0.0.1:20900/api/v1/alerts`. `pending` means that `for` is not over.
2. Does the router know it? `curl -s http://127.0.0.1:20902/api/v1/alerts`.
3. Is it silenced? `curl -s http://127.0.0.1:20902/api/v1/silences`. Is there a cause that hides it (`inhibitions`)?
4. `router_delivery_failures_total` grows: the receiver does not answer. The router goes on trying, at the latest every `retryMaxMs`.

## Too many messages

Do not silence first and think later. Look which of the four it is: no `for` (spikes), no `keepFiringFor` (flutter), too fine `groupBy` (one cause, many messages), or a rule about a cause that no customer feels. The last kind should become a ticket.

## Planned work

```
curl -s -X POST http://127.0.0.1:20902/api/v1/silences \
  -d '{"match":{"job":"shop"},"minutes":60,"by":"your name","reason":"new version"}'
```

A silence ends by itself. If the work takes longer, make a new one.
