# 16 Interview guide

"Design a system that counts clicks on ads." It sounds like a counter. It is a question about time, about failure, and about money.

## Questions to ask first

| Ask | Because |
|---|---|
| Are the numbers for a chart or for a bill? | It decides everything: exactness, finality, corrections. Here: both |
| How many clicks a day, how many ads, how large is the peak? | Assume a billion clicks, a million ads, a peak of five times the average |
| How soon must a number be visible, and how soon must it be final? | Two different answers. Assume 5 seconds and 2 minutes |
| Can clicks come late? How late? | Apps that were offline. Assume hours for a few |
| What counts as one click? | A double tap is one. This leads to an id for each impression |
| Which questions are asked? | Per ad and minute, and the top ads. Country or device type multiply the rows |
| Who removes false clicks, and when? | Simple rules at once, the rest later |

## A plan for 45 minutes

| Minutes | Do | Say this |
|---|---|---|
| 0–5 | Questions | "I will treat it as a billing system that also feeds a dashboard." |
| 5–10 | Estimate | 12,000 a second on average, 58,000 at the peak; small records; few result rows |
| 10–20 | Draw: collector, log, aggregator, store, report | "The log is the truth. Everything after it can be computed again." |
| 20–35 | Two deep dives: exactly once, and event time | Kill the worker on the whiteboard, at the worst moment |
| 35–40 | Hot ad, fraud, replay | "What is the largest single key, and does it fit on one machine?" |
| 40–45 | What breaks at ten times the size | Name the first bottleneck and what you would do |

If time is short, leave out storage engines and keep the crash. The crash shows whether the design is understood.

## The estimate

- 1,000,000,000 clicks ÷ 86,400 seconds = 11,574 a second; × 5 = 57,870 at the peak.
- A record is about 350 bytes: 57,870 × 350 = 20 MB a second into the log, 61 MB with three copies. That is not much for Kafka.
- 1,000,000,000 × 350 bytes = 350 GB a day; 7 days and three copies: 7.35 TB before compression.
- Results: if 100,000 ads get clicks in a minute, 100,000 × 1,440 = 144 million rows a day; at 100 bytes 14.4 GB. The results are 24 times smaller than the clicks, and that is the reason to aggregate.
- Say aloud what the numbers mean: **the number of records is no problem; keeping them exact is.**

## The core trade-off: fresh, final, exact

One number cannot be all three. A fresh number still changes. A final number had to wait. An exact number needs a look back at everything.

The answer is to have three moments and to name them: visible after a second ("not final"), final when the watermark has passed, corrected by a replay with a run number. Whoever tries to give one answer for all readers gets a dashboard that is too slow or a bill that changes.

## Deep dives

**How do you count exactly once?** You do not deliver once; you make a second delivery harmless. Put the position in the log and the counts into one transaction. After a crash the position tells exactly which records are counted. Add an epoch, because an old owner may wake up and write. Then draw what happens if the process dies
before, during and after the commit: before, nothing is saved; during, the database rolls back; after, the new owner starts behind it.

*"But the memory for duplicates is lost."* Yes, and it can be built again from the log, if the rule for a duplicate depends only on the log. This is the detail most candidates miss: counts and memory have different recovery.

**When is a minute over?** Never for sure. A watermark is a bet: the latest event time minus a delay. Choose the delay by measuring how late clicks are. Then handle what is later: count it beside, correct with a replay. Two traps to mention without being asked: a device with a wrong clock must not push the watermark, and a partition with no
traffic must not stop it.

**One ad gets a third of all clicks. What now?** Adding a random part to the key spreads the load, but two copies of a click then land on two machines. Spread by the device instead: the copies and the limit per device stay together. And while the split begins, some copies go the old way and some the new way, unless the way depends on something that is the same in all copies.
The time of the impression is.

**Why not let the database do it: one row per click and `count(*)`?** It works up to some thousand clicks a second, and it is a good first version: say so. The unique key makes it exact. It stops working because of the writes and because a chart over a day reads millions of rows.

**Flink, Kafka Streams or your own?** Flink for a team with many such jobs or with large state. Kafka Streams if the results stay in Kafka. In both cases you still have to explain how the result reaches the database exactly once. This folder has its own worker to show the parts.

**How would you know that it is right?** By adding up. Every record has one verdict; verdicts plus unreadable records must equal the length of the log. Then compare stream and replay every hour. A system for money needs a check that does not use the same path.

## Follow-up questions

| Question | Answer |
|---|---|
| Break the numbers down by country | add it to the key of the counts; 50 countries give up to 50 times more rows for large ads, but most ads have few. Alternatively a column store that reads the raw clicks. Do not add ten dimensions to the key: the product explodes |
| Count different people, not clicks | exact sets do not fit; use a HyperLogLog sketch for each ad and minute (12 KB, 0.8 % error); sketches of minutes can be merged into hours. Fine for a chart, not for a bill |
| Stop an ad at its budget | read the live numbers, not the final ones; accept that a few clicks come after the stop, or reserve budget in portions for each ad server |
| The rules had a bug for three days | repair, replay hour by hour, look at the held runs, publish; before and after are both kept |
| Kafka lost data | the bill is too low and nothing can prove it. This is why there are three copies with two in sync, and a copy in object storage |
| Can it run in two regions? | each region counts its own clicks from its own log; results are added at the end, as region is just one more part of the key. Copies across regions are found only by a replay over both logs |
| Why 8 partitions here? | it is a laptop. For the peak: 57,870 ÷ (clicks a second that one partition should carry). Choose double, because the number cannot be changed later |
| How do you test it? | rules as pure functions with random logs and fixed seeds; crashes at random places; a store that commits and then kills the process; a load test that ends with a comparison, not only with a latency |
| Delete the data of one person | the log has pseudonyms and lives 7 days; the counts hold no person |
| Why not serve from a cache? | the counts are read by key in a few milliseconds. A cache would add a second answer to "how many?" |

## Common mistakes

- Saying "Kafka gives us exactly once". It does inside Kafka. The database is outside.
- Counting by the time of arrival. After an outage of ten minutes, all clicks land in the eleventh.
- Closing windows by the wall clock. A worker that catches up after an hour would call everything late.
- Throwing late clicks away without counting them. Nobody then knows how much money is missing.
- Changing old numbers in place. The advertiser has a screenshot.
- A random part in the key without a word about duplicates.
- Using a sketch for the bill.
- Forgetting the quiet partition: the demo works, and at three in the morning nothing becomes final.
- Making the person who clicked wait for the database.

## What a strong answer sounds like

"The log is the truth, the counts are a cache that I can prove. I separate three moments: visible, final, corrected. I can kill any process at any time, and I can tell you which line makes that safe."
