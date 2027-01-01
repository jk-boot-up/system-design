# Measured results

**Machine:** 8 cores, 8 GB of memory, macOS; Docker's virtual machine has 4 GB. PostgreSQL, both Redis servers, both service nodes and the load generator share it. Other builds were running at the same time: the load average was @@UPTIME@@ when the test ended. Treat the numbers as a floor for this computer, not as the limit of the design.

**Command:** `./run.sh load`. It fills the boards with 1.4 million results (`seed.sql`, fixed seed), empties both Redis servers so that the shards are filled again, times SQL ranks, then runs `Load.java` for about a minute and a half.

**Method.** "As fast as possible" means 32 clients, each sending its next request when the last one is answered. In the steady parts requests are sent at fixed times, whether or not earlier ones are back, and the latency counts from the moment a request was due. So a pause of the server is not hidden.

## Requests

@@TABLE@@

- *Head*: ten rows of the season. *Rank* and *neighbours*: a random one of a million players.
- *Whole game*: two requests and two transactions, each with a commit to disk.
- *Overloaded*: three times what was reached before. Failed requests are nearly all quick refusals (503 `busy`). The line after it shows whether the service recovered.

## Filling the shards

@@ENTRIES@@ entries from PostgreSQL into four shards on two Redis servers: **@@REBUILD@@**. Memory of both servers afterwards: @@REDISMB@@, which is @@BYTES@@ bytes per entry.

## The rank by counting in PostgreSQL

Season board with a million players, `EXPLAIN (ANALYZE, TIMING OFF)`, the later of two runs:

| Rank | 100 | 10,000 | 100,000 | 500,000 | 990,000 |
|---|---|---|---|---|---|
| Time | @@SQL100@@ ms | @@SQL10K@@ ms | @@SQL100K@@ ms | @@SQL500@@ ms | @@SQL990@@ ms |

## The core alone

`cd services/leaderboard-service && ./gradlew bench`, Java 25.0.1, seed 42, best of five rounds after a warm-up. A million players:

| Operation | Time |
|---|---|
| Skip list: rank of a player | 1,628 ns |
| Skip list: move a player | 2,478 ns |
| Skip list: ten players from a random place on | 1,707 ns |
| Tree set: rank of a player | 19,407,117 ns |
| Sorted array: rank / move | 1,113 ns / 174,025 ns |
| Estimated rank from a summary with ε = 0.02 | 453 ns |

## What limits it

@@LIMITS@@
