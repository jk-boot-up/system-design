# Status

Work in progress; stages as they are finished.

- All 89 tests pass: 73 of `lock-node` (2 of them with five containers), 16 of `lock-client` (7 on PostgreSQL and Redis containers).
- The stack starts, `smoke.sh` and `run.sh demo`, `load` and `compare` pass. The load test showed that confirmed reads were slower than changes, because every turn
  of the loop began its own round. That is being changed (one round at a time); tests and measurements are then repeated.
