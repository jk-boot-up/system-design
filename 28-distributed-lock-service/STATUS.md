# Status

What was really run, on an Apple M2 laptop with 8 GB of memory, Docker with 4 processors and 4 GB, on 1 January 2027.

| Part | Result |
|---|---|
| Tests | 90, none failed: units, the simulator, five nodes in containers, PostgreSQL and Redis |
| Compose stack | five nodes and PostgreSQL, healthy, 1.1 GB of limits |
| Smoke test and demo | passed: a queue, a killed leader, a full restart, a frozen worker with and without tokens |
| Load test and comparison | no error, never two holders: [results](tests/performance/results.md) |
| Animation | every step played in a browser, in light and dark |
| Kubernetes | both overlays render; never applied to a cluster |

## Known weaknesses

- Nodes that have just started miss the goal of 50 ms for the slowest one percent.
- The members of the cluster are fixed; a change needs a restart of all nodes.
- The leader writes the snapshot in the same thread that serves requests. With much more state that would be a noticeable pause.
- All five nodes ran on one machine and one disk. The loss of a whole machine was never tested.
