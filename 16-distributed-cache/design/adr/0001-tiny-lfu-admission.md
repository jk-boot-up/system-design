# 0001 A new entry must earn its place
**Accepted.**

## Context
The memory is smaller than the data, so every new entry pushes another one out. The hit ratio decides how much work is left for the database: going from 72 % to 78 % hits sounds like a little, but it takes the misses from 28 to 22 of every hundred, which is a fifth of the database's work.

`EvictionBench` plays one million requests over 100,000 keys through every policy. Seeds are fixed. The oracle knows the future and cannot be beaten.

| Trace, cache for 10,000 of 100,000 keys | FIFO | LRU | SIEVE | W-TinyLFU | Oracle |
|---|---|---|---|---|---|
| Steady popularity (Zipf 0.99) | 68.67 % | 72.42 % | 77.24 % | **78.45 %** | 84.49 % |
| Flatter popularity (Zipf 0.80) | 42.80 % | 46.82 % | 54.54 % | **56.82 %** | 69.07 % |
| Steady, plus scans over 20,000 keys that are read once | 53.48 % | 55.60 % | 61.65 % | **62.34 %** | 67.59 % |
| Popularity that shifts every 100,000 requests | 68.29 % | **71.51 %** | 65.41 % | 68.19 % | 83.50 % |

## Options
| Option | What it gives | What it costs |
|---|---|---|
| First in, first out (FIFO) | A read changes nothing, so reads need no exclusive lock | The worst hit ratio in three of the four traces |
| Least recently used (LRU) | Simple; follows a change of taste at once | One scan by a report empties it; on the steady trace six points behind |
| SIEVE | A hit only sets a mark; close to the best on steady traces | Slow to let go: the worst on the shifting trace |
| W-TinyLFU (chosen) | Best on three of four traces; scans do no damage | Three lists and a sketch, about 16 bytes per expected entry; slower than LRU when tastes change |
| Least frequently used with exact counters | Good on steady traces | A counter for every key ever seen, and yesterday's favourites never leave |

## Decision
W-TinyLFU. A new entry waits in a window of one percent. When it falls out of the window, the frequency sketch compares it with the entry that would have to leave, and the less popular of the two goes. A tie goes to the entry that is already there. The policy is a setting (`EVICTION`), so LRU is one environment variable away.

## Consequences
- The sketch halves its counters after ten requests per counter of a row. That is the memory of the policy: the last trace shows that it is too long for a quick change of taste.
- The window is fixed at one percent. A window that adapts itself would win back part of the last row; it is a known next step, not hidden here.
- The copy on the other node only sees writes, not reads. After a failover its sketch knows little about popularity and learns it again within minutes.

## When to choose differently
News feeds and anything else where only the last hour matters: take LRU, or a much larger window. A cache in which every hit must be lock-free: take SIEVE. When the whole data fits into memory, none of this matters.
