# 16 Interview guide

"Design a metrics and monitoring system." This guide is a plan for 45 minutes, with the answers that the code in this folder can back up.

## Questions to ask first

| Question | Why it matters | Assumed here |
|---|---|---|
| Metrics only, or logs and traces too? | they need different stores | metrics only |
| How many targets, how many series each, how often? | gives every other number | 2 000 × 500, every 15 s |
| How long must samples be kept, and how fine? | decides on coarse copies | 15 days raw, 2 years by the hour |
| Who reads: people, alerts, or programs? | alerts read the newest minutes all the time, people read history rarely | both |
| How bad is a lost sample? A late alert? | decides on replication | a gap is fine, a missing alert is not |
| Do targets live long enough to be asked? | pull or push | nearly all |

## A plan for 45 minutes

| Minutes | Topic |
|---|---|
| 0–5 | the questions above; say what you leave out |
| 5–10 | the estimate |
| 10–18 | the picture: targets, scraper, store, query, rules, router; two copies |
| 18–30 | the store: head, log, chunk, block, index |
| 30–37 | alerts: waiting, firing, doubles, groups |
| 37–42 | growth: coarse blocks, splitting by target, asking many servers |
| 42–45 | what can fail, what you would watch, what you would do next |

## The estimate, spoken aloud

"2 000 targets with 500 series each are one million series. Every 15 seconds, that is 67 000 samples a second. A sample is 16 bytes, so 1.1 megabytes a second or 92 gigabytes a day. Neighbouring samples are alike, so I expect one to three bytes instead of sixteen: say 12 gigabytes a day, 180 for 15 days. That fits on one disk. The memory is the harder limit: each active series needs labels, an open chunk and index entries, about 2 600 bytes here. A million series are therefore some gigabytes. One large machine can do it, and I take two for safety."

The point of the estimate is the last sentence: this is **not** a problem that needs a cluster from the start.

## The trade-off at the centre

A general database can change, join and delete any row. Metrics need none of that. By giving it up we get about @RATIO@ times less space than a table with a primary key, writes that are only appends, and deleting by removing a folder. Everything else follows from this trade.

## Deep dives, with answers

**How does the compression work?** For the time, store the change of the distance between samples. Scrapes are regular, so it is nearly always zero: one bit. For the value, XOR with the one before. Equal values give zero: one bit. Similar values share the front bits, so store where the difference is and only those bits. Measured: 0.42 bytes for a constant, 2.23 for a busy counter, 7.44 for noise. *Mention that a chunk can only be read from its start, and that this is why it ends after 120 samples: 3.1 microseconds to its last value.*

**How do you find series?** An inverted index: for each label value a sorted list of series numbers. Intersect, the shortest list first, with growing steps through the long one. `!=` and patterns that accept "nothing" are solved by subtraction. In a million series, `metric_7` on `host42` is found in 15 microseconds.

**What if the process dies?** The log has every accepted sample. Replay stops at the first damaged record. The interesting case is a crash after the block was written and before the log was shortened: replay skips everything before the end of the newest block.

**How do you avoid counting twice while blocks are swapped?** Readers hold a shared lock while they collect samples. The swap takes the exclusive side for one short step in which the block appears and the head forgets.

**What does `rate` do when a process restarts?** A counter that falls has restarted at zero. 90, 100, 3 is a growth of 13. And samples do not lie on the edges of the window, so the growth is stretched to them, but never below the counter's zero.

**Why not average the p95 of all instances?** Because it is not the p95 of anything. One instance with 1 000 fast requests and one with 10 slow ones would count the same. Add the buckets, then take the quantile.

**How do two servers not send two messages?** They do not agree with each other; that would tie together what we made independent. Both report. The router removes the label that tells them apart and sees one alert. It ends when the last of the two says so, or when its time runs out.

## Follow-up questions, with answers

| Question | Answer |
|---|---|
| Ten million series? | Ten pairs. A target belongs to the pair that a hash of its address gives. A query layer asks all of them; sums, counts and maxima combine, quantiles combine as buckets. |
| Years of raw data? | Put finished blocks into object storage. They never change, so copying and caching are simple. Query servers read the index first and then only the byte ranges of the chunks they need. |
| Scrape every second? | Fifteen times the samples, the same number of series. Chunks fill in two minutes. CPU and disk grow, memory for labels does not. Do it only for the few targets that need it. |
| Why not Kafka in front? | It would absorb bursts, but scraping has no bursts: the server sets the pace. It would add a system that the monitoring depends on. With pushes from everywhere, the answer changes. |
| How would you see late or old samples? | Here they are refused once their hours are in a block. Allowing them needs a second head for old times and blocks that overlap. |
| Is `up == 0` always an outage? | No: it means "I cannot see it". The network between them may be broken. The second server gives a second opinion; a check from outside gives a third. |
| Why count age from the newest sample? | A machine with a wrong clock would delete everything at the start. |

## Common mistakes

- Starting with a list of products instead of the number of series.
- Sharding on the first drawing. One node carries a million series; show that you know when it stops.
- Forgetting that the label index, not the samples, fills the memory.
- Averaging quantiles.
- An alert without a waiting time, or one that has no end.
- Letting the monitoring depend on the systems it watches: the same database, the same queue, the same cluster.
- No answer to "and who tells you when the monitoring is dead?"
