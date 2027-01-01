# 01 High-level design

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/high-level-design--high-level-design.dark.svg">
  <img alt="High-level design diagram" src="diagrams/high-level-design--high-level-design.light.svg">
</picture>

## The parts and what each decides
**The client library** decides *where* and *whether*. It knows the ring, so it knows the owner. It knows how the last load went, so it knows whether to reload early. It knows how many loads are running, so it knows when to say no. An application that uses `LoadingCache.get(key, loader)` gets all of this and cannot forget any of it.

**The cache node** decides *what stays* and *who may load*. It has no idea what a product is. Its memory is 16 segments, each with its own lock, because even a read changes the eviction order.

**The voters** decide *who is in*. They are three ordinary cache nodes with one extra task. Nobody else can change the map.

**The database** is the truth. No step of any request treats the cache as a place where something is safe.

## The read path
Most requests end in one of two places: in the near cache, for the few hot keys, or at the owner, with one trip. Only a miss goes further, and of all callers that miss at the same moment only one goes to the database. SPEC section 6 has the seven steps.

The path was built backwards from the question "what does this do when it fails?":

| What fails | What the reader notices |
|---|---|
| The owner is silent | 150 ms once, then the circuit breaker skips the owner and reads go to the copy at once |
| The owner is replaced | Nothing; the copy is the new owner |
| Both nodes of a key are gone | One load per key |
| The whole cache is gone | Slower answers, and 503 for a part of them when the database is at its limit |
| The database is gone | Hits still work; misses fail |

## The write path
The application changes the database and then *deletes* the key. It does not write the new value, because two writers could arrive in the wrong order and leave the older value behind; two deletes cannot be in a wrong order. The delete is answered only when owner and copy have both done it. A row in the same transaction as the change makes a relay repeat the delete two seconds later, which covers a process that died in between and a key that was moving at that moment.

## Where a cluster map comes from
Each node pings the voters four times per second, and the voters ping everybody. When a voter notices a difference between the map and what it hears, it proposes a new map with the next epoch. With two of three votes the map is valid and spreads with the next pings. Clients fetch it twice per second and at once after a `MOVED`.

## How it grows
Start one more node with the same list of voters. It pings them, they vote it in, and the ring gives it about 1/n of the keys, taken in small pieces from everybody. The old owners send these entries to it in batches of 256 and forget what they no longer hold. Entries may arrive before the map does, so a node keeps what it did not hold before, and a sweep every five seconds removes what is foreign in two rounds. Until an entry has arrived it is an ordinary miss.

## What limits the whole
1. **The network of the fullest node.** At 600 bytes per answer, 1 Gbit/s is about 200,000 answers per second.
2. **One key on one node.** More nodes do not help; the near cache does.
3. **The database during a cold start.** The limit of concurrent loads decides how long that takes, not the cache.

## What was left out, and why
| Left out | Reason |
|---|---|
| Three copies | The second copy protects the database from a wave of misses. A third protects from two deaths within two seconds, for half as much memory again |
| Reads from the copy in normal times | The copy lags by the sets that are on their way; the near cache takes off more load |
| A push to all processes when a key changes | A lost message would need the time limit anyway, so the limit of one second is the design |
| Compression | Values of 400 bytes hardly shrink; for values above some kilobytes it belongs into the client, where the CPU is cheaper |
