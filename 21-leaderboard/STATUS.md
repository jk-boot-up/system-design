# Status

| Area | What was really run | Result |
|---|---|---|
| Unit tests | 69 tests of the core, the skip-list shards and the admission limit | passed |
| Container tests | 35 tests on PostgreSQL 18.7 and Redis 8.4.8: both stores under one contract, lost delivery, frozen and emptied Redis, closing by six nodes at once, the HTTP contract | passed |
| Compose stack | two nodes, PostgreSQL, two Redis servers; 1,488 MB of limits | started and healthy |
| Smoke test and demo | `./run.sh smoke`, `./run.sh demo`, with one Redis stopped and both emptied | passed |
| Web page | a whole game played in a browser against the stack | passed |
| Load test | `./run.sh load` with a million players | [results](tests/performance/results.md) |
| Micro-benchmark | `./gradlew bench` | in the results |
| Kubernetes | both overlays rendered with `kubectl kustomize` | never applied to a cluster |
| Workflow | `.github/workflows/leaderboard-leaderboard-service.yml` | written, not run |
| Animation | 8 scenarios, 55 steps, played in a browser without errors, screenshots looked at in light and dark | good |

## Known weaknesses

- **Overload.** At three times its capacity the whole set-up serves very little: most requests fail at the client before the service can refuse them. It recovers within seconds. Load must also be shed at the edge, which is not part of this folder.
- The containers of the service come close to their limit of 384 MB under load (368 MB seen). They were not killed in any run.
- The behaviour without PostgreSQL follows from the code but has no test.

## Open

- Undoing a ban; deleting a person's data by an endpoint.
- Partitions for `submission`, and removing `board_best` rows of closed boards.
- Replaying rounds to find believable false scores.
- A regular comparison of Redis with PostgreSQL; today a doubtful shard is filled again by hand (see the runbooks).
