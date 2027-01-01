# Status

Everything below was run on 2 January 2027 on the computer described in [results.md](tests/performance/results.md).

| Stage | State |
|---|---|
| places-service, with PostgreSQL and Redis in containers | 90 tests, 0 failed |
| friends-service, with PostgreSQL and Redis in containers | 36 tests, 0 failed |
| Stack of two nodes each, smoke test, two phones on two nodes | Passed |
| Load test | 2,552 searches a second without errors; 990 phones with 9,697 sights a second |
| Comparison of the indexes, and with PostgreSQL | Done |
| Documents, decisions, animation | Done |

## Known limits

- The goal of 50 ms for 99 of 100 searches is missed when both nodes work at their limit: 76 ms.
- Kubernetes files are rendered and checked, not applied to a cluster.
- Shards are described and not built.
