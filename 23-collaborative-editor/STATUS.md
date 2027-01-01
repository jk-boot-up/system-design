# Status

What was really run, on an Apple M2 laptop with 8 GB of memory, Docker with 4 processors and 4 GB, on 1 January 2027.

| Part | Result |
|---|---|
| Tests | 118 in Java, none failed: the merge with random edits, the server, PostgreSQL 18.7 and Redis 8.4.8 in containers, two whole servers with real WebSockets |
| Tests of the browser's half | 15, none failed, among them sessions recorded by the Java half |
| Compose stack | two editor servers, PostgreSQL and Redis, healthy, 1.1 GB of limits |
| Smoke test and demo | passed: merging, a tunnel, a lost receipt, Redis stopped, a server killed |
| Two people in Chromium | passed: typing at the same time, offline, closing the page, undo |
| Load test | no letter lost, all texts equal: [results](tests/performance/results.md) |
| Animation | every step played in a browser, in light and dark |
| Kubernetes | both overlays render; never applied to a cluster |

## Known weaknesses

- Above about 800 updates a second on this computer the goals for the slowest 5 percent are missed.
- A hundred writers in one text miss the goal for the receipt.
- A server takes 500 connections with 384 MB. Tomcat's buffers make each one expensive.
- Plain text only. How marks such as bold would be added is discussed in the interview guide.
- The database is a single one. Its failure was tested by stopping it, never with a standby that takes over.
