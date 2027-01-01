# Status

Written after each stage, so that work can go on from here.

| Stage | State |
|---|---|
| Both services compile | done |
| Unit tests | done, 2026-12-31: scheduler-service 66 run, worker-service 14 run, none failed |
| Container tests (PostgreSQL) | 2027-01-01: 35 run, 1 failed. Cause: the test worked out full hours in the time zone of the database session (India, half an hour off), so it counted 6 missed times and not 5; the code was right. Test fixed with times half an hour away from now; whole suite being repeated |
| Stack, smoke test, load test, demo | done, 2027-01-01: smoke 17 of 17; load 477 tasks/s in a burst of 5000; demo ran to its end; stack removed afterwards. A second load run to find the limit is queued |
| Documents | 16 of 18 written; capacity and interview guide wait for measured numbers |
| Animation | open |
| Kubernetes overlays | render with `kubectl kustomize`; not applied to a cluster |
