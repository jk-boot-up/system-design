# Specification

## The problem

An advertiser puts an ad on many pages and pays for each click. A page can produce a click twice (a double tap, a retry), late (a phone in an aeroplane), or falsely (a program, a site owner who wants the money). The system turns this stream into numbers that a person can be billed for.

Two readers want different things from the same clicks. The **dashboard** wants to see something now and does not mind if it changes. The **bill** wants a number that never changes without a trace. Most of the design comes from serving both from one stream.

## What it must do

| Id | Requirement | Where it is checked |
|---|---|---|
| F1 | Accept a click from a link on a page and send the person on | `CollectorIT`, smoke test |
| F2 | Accept groups of clicks from apps and partners, also hours old | `CollectorIT`, smoke test |
| F3 | Count clicks and money for each ad and minute, by the time the click happened | `PartitionAggregatorTest` |
| F4 | Bill one impression at most once | `AdjudicatorTest`, `aTokenCannotBeBilledTwiceHoweverLongSomeoneWaits` |
| F5 | Leave out clicks of crawlers, scripts, repeat clickers and click farms, and give the reason | `AdjudicatorTest`, `RecountTest` |
| F6 | Say for each minute whether its count is final, and refuse a bill before that | `ReportIT`, smoke test |
| F7 | Keep late clicks and put them on the bill later | `WorkerIT`, smoke test |
| F8 | Count any closed range again from the raw log and replace the numbers in one step | `WorkerIT` |
| F9 | Show the ads with the most clicks | `ReportIT` |
| F10 | Notice an ad that is too hot for one partition and spread it, without breaking F3 and F4 | `SketchAndSplitTest`, `WorkerIT` |

## How well it must do it

| Id | Requirement |
|---|---|
| N1 | **Exact.** Each record of the raw log is in the counts exactly once, whatever process dies at whatever moment |
| N2 | **Accountable.** Each record has exactly one verdict; the verdicts of all tables add up to the length of the log |
| N3 | **Fresh.** A click is visible within 5 seconds (99 of 100) |
| N4 | **Final soon.** A minute is final within 2 minutes after its end |
| N5 | **Never in the way.** A person who clicks waits at most 100 ms for the bookkeeping, also when Kafka is gone |
| N6 | **No accepted click is lost** when Kafka, PostgreSQL or a worker fails |
| N7 | One billion clicks a day, with a peak of five times the average, by adding machines and not by changing the design |

## What it does not do

- It does not choose ads, run auctions or stop an ad when its budget is used up. The price comes with the impression.
- It does not count impressions. The same pipeline could, but there are about a hundred times more of them, and other limits would apply.
- It does not break numbers down by country or device type. The [interview guide](16-interview-guide.md) discusses what that would cost.
- It does not detect organised fraud over weeks. It keeps the raw data and offers a safe way to correct the bill.

## Words

| Word | Meaning here |
|---|---|
| Impression | an ad was shown once to one person; the unit that can be billed once |
| Event time | when the click happened; the device says so, and it is never taken to be later than the receipt |
| Window | one minute of event time |
| Watermark | "all clicks up to this time have probably arrived"; the latest event time seen, minus a fixed delay |
| Late | a good click whose window was closed when it was read |
| Checkpoint | counts since the last time, and the position in the log, saved together |
| Epoch | a number that grows with every new owner of a partition; it keeps out old owners |
| Verdict | what was decided about one record: billed, or one of eight reasons why not |
| Replay | counting a closed range again from the raw log |
| Micros | millionths of a dollar |

## Rules for a click

A click is billed if all of these are true, checked in this order: its impression was not seen in the last 14 minutes; the user agent is not a crawler; it happened between 150 milliseconds and 10 minutes after the impression; it is among the first 3 of its device and the
first 60 of its network address for this ad in this minute; and its window is still open. All limits are settings.

One relation between the settings is checked when a worker starts. Ids must be remembered for longer than *life of an impression + watermark delay + one window*, plus one minute because ids are kept in whole minutes. Otherwise a kept token could be billed twice. With the
defaults: 10 min + 30 s + 1 min + 1 min = 12.5 minutes, and the memory is 14.

## Failure behaviour

| What fails | Person who clicks | Live numbers | Bill |
|---|---|---|---|
| A worker | nothing | up to about 10 s older for its partitions | correct |
| Kafka | sent on after 100 ms | stand still | correct after a replay; many clicks of the outage are late |
| PostgreSQL | nothing | stand still, then catch up | correct |
| A collector | the next one answers | nothing | clicks in its memory that were not yet stored are lost: at most those of the last milliseconds, or up to 5 seconds of web clicks if Kafka fails at the same time |
| The report API | nothing | not readable | correct |

The third column of the collector row is the one honest gap in N6. It is discussed in [ADR 0005](adr/0005-acknowledge-and-spill.md).

## Done when

All tests in the third column pass; the smoke test passes on the local stack; after a minute of load the billed clicks equal the sent ones, less the copies; and a killed worker changes no number.
