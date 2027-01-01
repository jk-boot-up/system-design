# Capacity and performance

## 1. From members to commands

Assumptions for a medium-sized market; each is a guess to be replaced by real figures.

| Step | Calculation | Result |
|---|---|---|
| Members with programs | | 200 |
| Orders, cancels and changes of each, on a day | | 500,000 |
| Commands a day | 200 × 500,000 | 100 million |
| Trading day | 8 h × 3,600 | 28,800 s |
| Average rate | 100,000,000 / 28,800 | 3,472 commands/s |
| Busiest second, with the open and news | 30 × average | about 100,000 commands/s |
| People who watch prices | | 50,000 |

The peak is what counts. Thirty times the average sounds like much, but everybody reacts to the same news in the same second.

## 2. Bandwidth and storage

| What | Calculation | Result |
|---|---|---|
| Commands in, peak | 100,000 × 64 bytes × 8 | 51 Mbit/s |
| Journal to the standby, peak | the same | 51 Mbit/s |
| Events, peak | 100,000 × 3 × 80 bytes × 8 | 192 Mbit/s for each feed |
| Journal a day | 100 million × 64 bytes | 6.4 GB |
| Events a day | 300 million × 80 bytes | 24 GB |
| Ten years of journals, 250 days each | 6.4 × 2,500 | 16 TB for one copy |
| Live pictures | 50,000 viewers × 10 a second × 600 bytes × 8 | 2.4 Gbit/s |

The book for the viewers needs far more bandwidth than trading itself. It is the part that has to be spread over many gateways or a content network; the engine notices nothing of it.

## 3. Memory of the engine

| Structure | Calculation | Size |
|---|---|---|
| Order pool | 524,288 × 34 bytes | 18 MB |
| Price levels | 4 instruments × 2 sides × 65,536 × 20 bytes | 10 MB |
| Order index | 1,048,576 places × 16 bytes | 17 MB |
| Dedup window | 524,288 × 16 + 262,144 × 8 bytes | 10 MB |
| Accounts | 10,000 × (16 + 4 × 16) bytes | 1 MB |
| Rings | 16,384 × 64 × 2 + 32,768 × 80 bytes | 5 MB |

About 61 MB. The container has 320 MB. For 3,000 instruments the levels would need 3,000 × 2.6 MB = 7.9 GB: then a window of prices that moves with the market is the better choice.

## 4. What was measured here

Machine, commands and complete output are in [results.md](../tests/performance/results.md).

{{SUMMARY}}

## 5. Where the time goes

{{WHERE}}

## 6. The bottleneck, and how one sees it

{{BOTTLENECK}}

Little's law helps to check such figures: orders under way = rate × time in the system. {{LITTLE}}

## 7. Ten times as much

1,000,000 commands a second at the peak.

- **Matching**: the core alone does 1.57 million a second here, but at a load close to that the queue in front of it grows. Cut by instrument into four groups with their own sequencer and journal.
- **Money**: give each member a limit for each group, and move limits on request. This is the price of cutting.
- **Disk**: 64 MB/s in batches is easy for an NVMe disk.
- **Reading**: one network thread becomes too slow. Several front machines check the form of orders and send them in large pieces to the sequencer. Their packets need arrival times from the
  network card, or fairness suffers.
- **Feeds**: 1.9 Gbit/s for each reader. Use multicast, or a broker behind one reader.

## 8. A hundred times as much

No single book has that. A hundred times as much means many markets: more groups in more places, each of them like this one. The busiest single book sets the limit that cannot be divided,
and for that one book the only ways are a faster core, fewer instructions and a shorter way to the disk.

## 9. Kernel bypass and its relatives

What could be removed, in the order of effect for this design:

| Step | What it removes | What it costs |
|---|---|---|
| A log device with its own power supply, or confirming from the memory of the standby | most of the forced write | hardware, or a weaker promise |
| `IDLE=spin`, one core for each thread, no other programs | waking a thread, some 10 to 50 µs each time | seven cores at 100% |
| Huge pages, all memory touched at the start | misses in the address tables | configuration; the second part is done here |
| Network cards that are read from the program (kernel bypass) | interrupts, the network stack, one copy | special cards, own code for lost packets, fewer tools for finding faults |
| Matching in hardware | the processor | another profession |

Kernel bypass is the fourth line of this table and not the first. It saves tens of microseconds. As long as an order waits milliseconds for two disks, nobody would notice.

## 10. What could not be tried on this computer

- Two machines, a real network between them, and the speed of light between two buildings.
- Cores that belong to one thread. Docker has four processors here and shares them with other containers; the longest waits in the results are mostly caused by that.
- Network cards for kernel bypass, and clocks that agree within a microsecond.
