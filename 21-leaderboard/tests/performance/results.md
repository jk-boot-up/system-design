# Measured results

**Machine:** 8 cores, 8 GB of memory, macOS; Docker's virtual machine has 4 GB. PostgreSQL, both Redis servers, both service nodes and the load generator share it. Other builds were running at the same time: the load average was 6.27 when the test ended. Treat the numbers as a floor for this computer, not as the limit of the design.

**Command:** `./run.sh load`. It fills the boards with 1.4 million results (`seed.sql`, fixed seed), empties both Redis servers so that the shards are filled again, times SQL ranks, then runs `Load.java` for about a minute and a half.

**Method.** "As fast as possible" means 32 clients, each sending its next request when the last one is answered. In the steady parts requests are sent at fixed times, whether or not earlier ones are back, and the latency counts from the moment a request was due. So a pause of the server is not hidden.

## Requests

| Load | A second | p50 | p95 | p99 | Served | Refused | Failed |
|---|---|---|---|---|---|---|---|
| head of the board | 1,701 | 13.5 ms | 51.9 ms | 113.7 ms | 10,225 | 0 | 0 |
| rank, counted in all shards | 1,176 | 21.4 ms | 64.5 ms | 109.0 ms | 7,074 | 0 | 0 |
| rank, auto (mostly estimated) | 2,250 | 9.9 ms | 38.4 ms | 62.7 ms | 13,530 | 0 | 0 |
| five neighbours each way | 1,031 | 21.9 ms | 82.2 ms | 184.2 ms | 6,210 | 0 | 0 |
| whole game (run and score) | 479 | 57.4 ms | 145.0 ms | 236.5 ms | 3,843 | 0 | 0 |
| mixed, as fast as possible | 1,551 | 11.1 ms | 73.3 ms | 120.9 ms | 12,436 | 0 | 0 |
| mixed, steady at half of that | 775 | 1.5 ms | 11.0 ms | 32.4 ms | 11,625 | 0 | 0 |
| mixed, overloaded | 66 | 14158.3 ms | 16948.8 ms | 17295.0 ms | 1,279 | 3,098 | 18,873 |
| mixed, steady again | 681 | 8.7 ms | 221.5 ms | 484.4 ms | 3,405 | 470 | 0 |

- *Head*: ten rows of the season. *Rank* and *neighbours*: a random one of a million players.
- *Whole game*: two requests and two transactions, each with a commit to disk.
- *Overloaded*: three times what was reached before. *Refused* is a 503 from the service, *failed* is no answer within 10 seconds or no connection. The line after it starts three seconds later and shows whether the service recovered.
- Rates and latencies count served requests only.

## Filling the shards

1,400,030 entries from PostgreSQL into four shards on two Redis servers: **11.0 seconds**. Memory of both servers afterwards: 133 MB, which is 100 bytes per entry.

## The rank by counting in PostgreSQL

Season board with a million players, `EXPLAIN (ANALYZE, TIMING OFF)`, the later of two runs:

| Rank | 100 | 10,000 | 100,000 | 500,000 | 990,000 |
|---|---|---|---|---|---|
| Time | 0.2 ms | 1.2 ms | 10.9 ms | 37.7 ms | 97.0 ms |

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

- **Whole games: the commit.** Each game is two transactions, and each waits for the disk. 479 games a second are about 958 commits.
- **Reads: processor time of the whole computer.** A head comes from memory and still reaches only 1,701 a second, in the same range as ranks that ask every shard. So the stores are not the limit. HTTP, JSON, Docker's port forwarding and the load generator are, all on the same cores.
- **Noise.** Other builds ran beside the test. Differences of a third between two lines mean nothing here; the estimate ("auto") and the count in all shards differ by nearly two.
- **Overload, three times too much: bad, and worth knowing.** Of 23,250 requests 1,279 were served, 3,098 refused at once, and 18,873 failed at the client, mostly by its own limit of 10 seconds. The limit of 32 requests per node protects the database and the memory. It cannot help requests that wait for a connection in front of the service, in Docker's port forwarding and in the generator, which opens thousands of connections from one process. Load has to be shed at the edge as well. Nothing crashed, and in the five seconds after the overload the service again answered 681 of 775 requests a second and refused the rest.
