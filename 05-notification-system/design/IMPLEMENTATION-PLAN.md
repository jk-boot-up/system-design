# Implementation plan
| # | Item | Done when | Status |
|---|---|---|---|
| I1 | Backoff, templates, quiet hours, failover | unit tests incl. DST | ✅ |
| I2 | Schema, store, atomic create, idempotency | concurrent same-key requests → one notification | ✅ |
| I3 | Dispatcher: claim, retry, dead, permanent, lease takeover | 6 concurrent dispatchers: zero double sends | ✅ |
| I4 | Preferences, suppression, rate limit, priorities | tests per reason | ✅ |
| I5 | Compose, k8s, CI, smoke | smoke passes | ✅ (CI not run here) |
| I6 | Real providers, receipts, template API | | ⏳ |
