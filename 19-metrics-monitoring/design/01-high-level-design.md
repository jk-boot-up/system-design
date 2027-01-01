# 01 High-level design

## The whole in one picture

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/high-level-design--the-whole-in-one-picture.dark.svg">
  <img alt="The whole in one picture diagram" src="diagrams/high-level-design--the-whole-in-one-picture.light.svg">
</picture>

## Why these parts

**Everything of one server is in one process.** Scraping, storing, querying and alerting share one memory and one disk. A rule reads a sample a moment after it was scraped, without a network in between. That matters most when the network is the thing that is broken. The price is that one process is also the unit of size: when it is full, targets must be split over several (document 14).

**The alert router is separate** because it has the opposite need. The servers must be independent of each other; the router must see both, or every person would be called twice.

**Two equal copies instead of a cluster.** Each scrapes everything and shares nothing. Losing one costs a gap in its graphs and no alert at all ([decision 0007](adr/0007-two-independent-servers.md)).

## The life of a sample

1. The scraper reads the text of a target. The part of each line before the value names the series. After the first scrape it is found in a map of the target, so labels are parsed once and not 5 760 times a day.
2. `Head.append` takes one lock, checks each sample (is it newer than the last one of its series, is it not in a block already?), writes one record to the log, then adds the samples to the open chunks.
3. After 120 samples, or at the border of a block, the chunk is closed and a new one begins.
4. When the head holds one and a half blocks, maintenance writes the older two hours as a block, lets the head forget them, and shortens the log.
5. From each raw block two coarse ones are made, with one window for 5 minutes and for one hour.
6. Three blocks become one, and three of those become one again.
7. Blocks disappear when their newest sample is older than their retention.

## The hard parts

| Hard part | Answer | Detail |
|---|---|---|
| A million series, a few bytes for each sample | delta of delta, XOR, bit by bit | [0003](adr/0003-bits-chunks-and-their-length.md) |
| Find 40 series among a million | sorted lists of numbers per label value; the shortest list leads | document 06 |
| Move data without a gap or a double | the head's lower limit rises first; the swap is one short exclusive step; replay skips what is in a block | document 05 |
| Labels that explode | refuse openly at three places | [0004](adr/0004-cardinality-is-limited-at-three-places.md) |
| Ninety days in a second | coarse blocks with seven numbers a window | [0008](adr/0008-seven-numbers-a-window.md) |
| Alerts that people still read | waiting time, slow end, groups, one message for two servers | [0006](adr/0006-from-many-alerts-to-one-message.md) |

## Consistency, in plain words

- One server gives a reader every sample whose append has finished. There is no delay inside a server.
- The two servers are not equal at any moment. They scrape the same targets at slightly different instants.
- A query over many series is not a snapshot of one instant. Series of different targets were scraped at different times, up to one interval apart. This lies in the nature of pulling and not in the store.

## What was left out on purpose

Discovery, a query layer over many servers, blocks in object storage, native histograms, and roles for users. Document 14 says when each becomes necessary.
