# 5. From one process to many

Length: about 5 minutes (about 650 words). Checked against: [ADR 0004](../adr/0004-single-process-first.md), [HLD](../01-high-level-design.md), [STATUS](../../STATUS.md). Everything here is a design; none is built.
Acronyms spelled out: URL, SimHash (similarity hash), JavaScript, SQL not used.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. One process can crawl a bounded site. The web needs many machines. Here is the plan, and the reason it should work, and a clear statement that it is not built.

## Scene 2: What breaks first (60 s)
**On screen:** one process: memory-only state; restart loses running crawls; one network connection pool.
**Narration:** In one process everything is in memory. A restart loses every running crawl. The pages are only counted, not stored. And one machine has limited bandwidth. Each of these needs a change.

## Scene 3: Partition by host (110 s)
**On screen:** INPUT: `hash(host) mod P`. RESULT: crawler 0 owns hosts a.com, d.com; crawler 1 owns b.com, e.com. Links to another partition → Kafka topic.
**Narration:** The key idea: give each host to one crawler. Take the hash of the host name, modulo the number of crawlers. Every address of that host goes to the same crawler. [pause] That means politeness needs no coordination. The crawler that owns a host is the only one that ever contacts it. And the frontier we already have, one queue per host, is already shaped for this. [pause] A link to a host owned by someone else is sent over Kafka to its owner. The Bloom filter is also per partition, because each partition sees only its own hosts.

## Scene 4: Durable queue and page store (80 s)
**On screen:** frontier on a durable queue; page bodies to object storage; metadata to a database; "resume after restart".
**Narration:** The frontier also becomes durable. A crashed crawler restarts and continues from its queue. Page bodies go to object storage, and metadata to a database. In this version none of that exists, and the limit is stated in the architecture decision record.

## Scene 5: Other open items (70 s)
**On screen:** list: near duplicate detection with SimHash; recrawl scheduling; JavaScript rendering; sitemaps; priority ordering; real throughput test.
**Narration:** More is missing. Near duplicate pages, found with a similarity hash. Deciding when to visit a page again. Pages that need JavaScript to show their links. Sitemaps. Priority ordering, so important pages come first. And a real throughput test, which needs many independent sites.

## Scene 6: Closing (15 s)
**Narration:** Give each host one owner, and most of the hard parts stay local. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
