# 14 Capacity and performance

## From users to machines

| Step | Calculation | Result |
|---|---|---|
| Messages per day | 100,000,000 users × 40 events | 4,000,000,000 |
| On average | 4,000,000,000 ÷ 86,400 s | 46,300 per second |
| At the peak | × 4 | 185,000 per second |
| Written by producers at the peak | 185,000 × 600 bytes | 111 MB/s |
| Copied between brokers (two more copies) | 111 × 2 | 222 MB/s |
| Read by four groups | 111 × 4 | 444 MB/s |
| Leaving all brokers together | 222 + 444 | 666 MB/s |
| Per day | 4,000,000,000 × 600 bytes | 2.4 TB |
| Seven days, three copies | 2.4 × 7 × 3 | 50.4 TB |
| Compressed three to one by the producers | ÷ 3 | 16.8 TB |
| Brokers with 4 TB each, filled to 70 % | 16.8 ÷ (4 × 0.7) | 6 |
| Network per broker, leaving, compressed | 666 ÷ 3 ÷ 6 | 37 MB/s, 3 % of a 10 Gbit/s connection |
| Writing per disk, compressed | 333 ÷ 3 ÷ 6 | 19 MB/s |
| Partitions | 185,000 ÷ 5,000 per consumer = 37, with room | 48 |
| Copies per broker | 48 × 3 ÷ 6 | 24 |

**The space on the disks decides the number of brokers**, by far. Network and disks would be content with one. This is typical for a queue that keeps messages for days, and it is why large installations move old segments to cheap object storage.

**Memory.** Consumers that are at the end should find their messages in the page cache. At the peak one broker writes 19 MB/s; with 9 GB of page cache (16 GB minus heap and system) it holds about eight minutes. A group that is less than eight minutes late never touches the disk.

**When a broker has died** it must copy what it missed. After one hour at the average rate that is 46,300 × 600 ÷ 3 × 3,600 = 33 GB for the whole topic, half of it for this broker (each holds half of the partitions): 17 GB, at 200 MB/s less than two minutes. An empty
broker copies 2.8 TB: almost four hours. During these hours one more failure stops writing on its partitions.

## Measured here

@@RESULTS@@

## What limits what

| Where | The limit | How one sees it |
|---|---|---|
| One partition with `acks=all` | one batch per round trip: 64 KB ÷ round trip | batches grow to their full size, the producer's buffer fills |
| One producer process | making messages, one small object per message | the producer's processor is busy, the brokers are not |
| One broker here | processor time: three brokers, the controller, the tools and the rest of this computer share eight cores | |
| One broker in production | disk space, then network | |
| One group | its slowest partition | lag of one partition |
| The cluster | the controller: every election is one forced write | elections take seconds after the loss of a broker |

## Ten times, a hundred times

| | 10 times: 1.85 million per second | 100 times: 18.5 million per second |
|---|---|---|
| Written | 1.1 GB/s | 11 GB/s |
| Kept, compressed | 168 TB | 1.7 PB |
| Brokers of this size | 60 | 600 |
| Partitions | 480 | 4,800 |
| Breaks first | the time to copy a lost broker; restarts one by one take hours | the single controller, and the thought of one cluster |
| Change | old segments to object storage: brokers hold hours instead of days, and 15 are enough for the traffic | several clusters by business area; a replicated controller; consumers that read copies in their own zone |

Ten times more needs no new idea, because partitions do not know each other. A hundred times more is a different organisation, not a faster program.
