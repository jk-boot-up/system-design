# Video scripts

Scripts for the videos in the [video plan](../VIDEO-PLAN.md). Rules: see the [URL shortener scripts](../../../01-url-shortener/design/video-scripts/README.md).

| # | Script |
|---:|---|
| 0 | [The Dynamo-style store and the pastebin on top](00-overview.md) |
| 1 | [Consistent hashing and replication](01-ring-and-replication.md) |
| 2 | [Vector clocks and conflicts](02-vector-clocks.md) |
| 3 | [Quorums, sloppy quorum, hinted handoff, read repair](03-quorums-and-handoff.md) |
| 4 | [Paste ids, delete tokens and expiry](04-pastes.md) |
| 5 | [What is not durable yet](05-durability-gap.md) |

Checked against `kv-node` (`core/HashRing`, `Coordinator`, `VectorClock`, `application.yml`: n 3, r 2, w 2, 128 virtual nodes, 500 ms timeout),
`paste-service`, the ADRs, [09 API](../09-api-catalogue.md) and [14](../14-capacity-and-performance.md). Said plainly: nothing is durable (memory only),
there is no anti-entropy and no load test, and the only failure measured end to end is one node stopped (20 of 20 pastes, 14 hints delivered).
