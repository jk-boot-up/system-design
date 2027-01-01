# 0008: Snapped positions, settings with an epoch, sharing off by default

Status: accepted

## Context

A position tells where somebody lives, prays and sleeps. Three attacks are cheap for a "friend":
- **Averaging**: if each position gets fresh random noise, the mean of a night of them is the bed.
- **Measuring from three sides**: pretend to be at three spots, read three distances, draw three circles.
- **The late message**: switch sharing off, and a node that has not heard of it yet publishes once more.

## Options

| Option | Averaging | Three sides | Cost |
|---|---|---|---|
| Exact position, coarse distance | – | Works: walk until the number changes, that is a circle of exact size | None |
| Fresh noise each time | Works: 5,000 samples of 500 m noise find the home within 30 m (`PrivacyTest`) | Works after averaging | None |
| Noise fixed for each place and person | Fails | Fails | A secret for each person, and a table of places: complex to get right |
| **Centre of a grid cell of 1 km** | Fails: always the same value | Finds the centre of the cell | Up to 0.71 km wrong; in an empty area a cell may hold one house |

For the late message: hope that it is rare; a lock around every publication; or a number that grows with each change of the setting (a fencing token).

## Decision

1. Sharing is OFF until the person switches it on, and only people who *both* agreed are friends.
2. APPROXIMATE replaces the position by the centre of its cell of about 1 km **before** it leaves the node. Redis, other nodes and phones never have the exact one,
   and distances are computed from the snapped one.
3. The setting has an `epoch` that grows with every change. Each publication carries it, and the script in Redis refuses an older epoch than it knows. A node that missed the news
   gets "outdated", reads the setting again, and only then goes on.
4. No history: the latest position lives 120 seconds in Redis and nothing is written to disk.

## Consequences

- When the call to switch sharing off returns, the old position is gone from Redis and no node can bring it back. If Redis cannot be reached, the call fails with 503 and says that
  the old position may stay visible for up to 120 seconds. It does not pretend.
- What a friend's phone has already received cannot be called back.
- The guard is kept for one hour. In production the positions need a Redis that does not evict keys; the small local one may (`allkeys-lru`).
- A cell in the desert may contain a single house. A stronger promise ("at least 50 people live in this cell") needs population data and cells of different sizes.

## When to choose differently

An emergency service needs the exact position and a legal basis. For statistics over many people, add noise to the *counts* instead and never store the people.
