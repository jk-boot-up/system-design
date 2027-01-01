# Status

What was really run, on an Apple M2 laptop with 8 GB of memory, Docker with 4 processors and 4 GB, on 1 January 2027.

| Stage | Result |
|---|---|
| Unit, cluster and container tests | all passed, with `./run.sh test` |
| Compose stack | six containers, healthy, 1.6 GB of limits |
| Smoke test and demo | passed: a stampede, a hot key, a killed node, growth and shrinking |
| Load test | no failed request, also while a node died: [results](tests/performance/results.md) |
| Comparison with Redis | run twice, same file |
| Animation | every step played in a browser, in light and dark |
| Kubernetes | both overlays render; never applied to a cluster |

## Known weaknesses

- The goals for the slowest one percent of reads were not reached under load on this laptop, see [document 14](design/14-capacity-and-performance.md).
- After a node comes back, the cluster is slower for some seconds.
- Votes on the cluster map are kept in memory, so the agreement relies on time after a restart.
- No encryption between nodes, and one password for all.
