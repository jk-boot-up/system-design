# Implementation plan
| # | Item | Done when | Status |
|---|---|---|---|
| I1 | Schema, store with ordered seat locking | 50 buyers, 1 seat: 1 winner | ✅ |
| I2 | Hold, release, expiry (lazy + sweeper) | expired seats resell with no sweeper | ✅ |
| I3 | Confirm: payment, idempotency, refund | double confirm = one booking; slow payment refunded | ✅ |
| I4 | Waiting room | in order, rate-limited, pass required | ✅ |
| I5 | Compose, k8s, CI, smoke | smoke passes | ✅ (CI not run here) |
| I6 | Payment webhooks, reconciliation, seat-map push | | ⏳ |
