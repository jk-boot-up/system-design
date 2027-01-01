# Status

| Stage | State |
|---|---|
| Unit tests | 2027-01-01: scheduler-service 66, worker-service 14, all passed |
| Container tests (PostgreSQL 18.7) | 2027-01-01: 35, all passed: firing 10, queue 12, whole nodes 7, HTTP 6 |
| Smoke test on the compose stack | 2027-01-01: 17 of 17, with a killed worker, a frozen worker and a killed scheduler |
| `./run.sh demo` | ran to its end; both endings of the frozen worker were seen, with and without the token |
| Load test | run twice; [results](tests/performance/results.md): 477 and 436 tasks per second in a burst of 5000, 99 % fired within 86 ms at 204 runs per second |
| Timing wheel benchmark | run twice |
| Documents, decision records, animation | written from the code and the numbers above; animation opened in a browser, every step |
| Kubernetes overlays | render with `kubectl kustomize`; **not** applied to a cluster |
| GitHub workflows | written; **not** run |

## A finding worth keeping

One container test failed on 2027-01-01 and counted 6 missed fire times where it expected 5. The code was right. The test had set the overdue time with `date_trunc('hour', now())`, and PostgreSQL works that out in the time zone of the session, which the driver takes from the computer: India, half an hour away from UTC. The "full hour" was therefore half past in UTC, and in every second half hour one
more fire time of `0 * * * *` fitted in. The test now calculates in UTC and stays half an hour away from the nearest fire time. The scheduler itself never rounds times in SQL.

## Known weaknesses

- One PostgreSQL primary takes every write. Ends of tasks are single transactions; batching them is the next step for throughput and is not written.
- No fairness between tenants beyond priorities and a limit on jobs.
- One worker token opens the payloads of all tenants.
- Changes of job definitions are not recorded with their author.
- The goals for 100 million executions a day and 99.95 % are arithmetic, not measurements.
