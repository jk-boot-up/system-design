# Leaderboard

Who is best, and where am I among a million? Scores are kept in PostgreSQL, boards are sorted sets in Redis, cut into shards by player. A skip list written by hand shows how a rank can be found without counting. Ranks near the top are exact; in the tail they are estimated, with a proven margin of 1 %. Redis may lose everything at any time and is filled again.

Java 25 · Spring Boot 4.2 · PostgreSQL 18 · Redis 8.4 · Lua · Testcontainers

**Start here:** [animated walkthrough](design/walkthrough/index.html), eight scenarios read aloud · [high-level design](design/01-high-level-design.md) · [interview guide](design/16-interview-guide.md) · [decisions](design/adr/README.md) · [status](STATUS.md)

## Run it

```bash
./run.sh up      # PostgreSQL, two Redis servers, two service nodes; then open http://localhost:21181 and play
./run.sh demo    # the story in the terminal
./run.sh smoke   # the checked journey, with one Redis stopped on the way
./run.sh test    # 102 tests, 35 of them on real PostgreSQL and Redis
./run.sh load    # a million players, about a minute of load
./run.sh down    # stop and delete the data
```

Tools and settings are in the [prerequisites](PREREQUISITES.md). The micro-benchmark of the core: `cd services/leaderboard-service && ./gradlew bench`.

## What to look at

| Question | Where in the code | What we found |
|---|---|---|
| How can a list count? | [RankedSkipList](services/leaderboard-service/src/main/java/com/jkbootup/leaderboard/core/RankedSkipList.java) | rank among a million in 1.6 µs; walking a tree set takes 19 ms |
| Why not simply SQL? | [ADR 0001](design/adr/0001-sorted-sets-not-sql-ranks.md) | @@SQL100@@ ms at rank 100, @@SQL990@@ ms at rank 990,000 |
| How are ties decided? | [RankKey](services/leaderboard-service/src/main/java/com/jkbootup/leaderboard/core/RankKey.java) | score and time in 53 bits |
| Shard by player or by score? | [ADR 0004](design/adr/0004-shard-by-player.md) | by score, one shard of four took 48 % of the writes |
| How wrong is an estimate? | [RankSummary](services/leaderboard-service/src/main/java/com/jkbootup/leaderboard/core/RankSummary.java) | 0.36 % on average, never above 1 % |
| What if Redis is empty? | [Rebuilder](services/leaderboard-service/src/main/java/com/jkbootup/leaderboard/service/Rebuilder.java) | @@ENTRIES@@ entries filled in @@REBUILD@@ |
| How fast is all of it? | [results](tests/performance/results.md) | @@TOPRPS@@ heads, @@EXRPS@@ exact ranks, @@GAMERPS@@ whole games a second |

## What runs on this computer and what does not

| What | Here | Why not, and what stands in |
|---|---|---|
| The service with two nodes, PostgreSQL, two Redis servers | yes, 1,488 MB at most | |
| A board with a million players | yes, @@REDISMB@@ of Redis memory together | |
| 60 million entries on the open boards | no | about @@REDISGB@@ GB of Redis memory; the virtual machine for Docker has 4 GB. The million is measured and scaled by arithmetic in [14](design/14-capacity-and-performance.md) |
| 100 shards on many servers | no | one computer has 8 cores. Four shards on two servers run; the cost per shard is measured |
| 17,400 reads a second at peak, through a network and an edge cache | no | load generator, service and stores share 8 cores here. The limit reached here is in the results |
| Failover of PostgreSQL to a standby | no | not built; the behaviour without PostgreSQL is described in the [runbooks](design/15-runbooks.md) |
| Kubernetes | files only | they render with `kubectl kustomize`; no cluster fits beside the stack in 8 GB |

## Folders

```
21-leaderboard/
├─ run.sh                       the one command
├─ services/leaderboard-service
│  └─ src/main/java/…/core      order, skip list, shards, estimate, windows: plain Java
│                   …/store     SQL, Redis and skip-list shards behind one interface
│                   …/service   transactions, relay, filling, closing, reading
│                   …/api       HTTP
│     src/main/resources/lua    seven small scripts
├─ deploy/compose, deploy/k8s
├─ tests/e2e                    demo and smoke test
├─ tests/performance            seed, load generator, results
└─ design/                      documents, decisions, walkthrough
```

Ports on `127.0.0.1`: 21132 PostgreSQL, 21178 and 21179 Redis, 21181 and 21182 the service.
