# 0010 Hot keys live in the application
**Accepted.**

## Context
Sharding spreads keys, not requests. If one product is on television, all of its requests go to the one node that owns it, and with 24 nodes the other 23 do not help. With Zipf 0.99 over 100,000 keys the most popular key alone gets about 8 % of all requests; at one million requests per second these are 80,000 per second for one key.

## Options
| Option | What it gives | What it costs |
|---|---|---|
| Read from the copy too | Twice the reads per key | Only a factor of two; the copy can be a little behind |
| Several names for a hot key (`key#1` … `key#8`) | Eight times the reads | Eight deletes per change, and every client must know which keys are split |
| A near cache for everything | Most reads never leave the process | Memory in each process for keys that are not hot, and old values for all of them |
| A near cache for hot keys only, one second (chosen) | The load per hot key is one request per second and process | Another process can show an old value for up to a second |

## Decision
The node counts one request in sixteen and says in its answer whether a key had more than 500 requests in the last second. The client keeps such a value for one second, at most 1,000 of them.

## Consequences
- 100 processes send about 100 requests per second for a hot key, whatever the number of users is.
- The process that makes a change removes the key from its own near cache at once. Others show the old value for up to one second. That is written in the specification as a promise with a number.
- The first second of a sudden rush still goes to the node, because the counting looks at the last full second.
- It works for reads only. A hot counter needs another design, for example adding up in each process and writing the sum.

## When to choose differently
If even one second is too old (a balance, the last item in stock), do not cache it here at all. If writers must clear the near caches of all processes, add a channel that announces changes, and accept that a lost message needs the time limit anyway.
