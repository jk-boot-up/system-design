# 0004 Backoff with full jitter, bounded attempts, DEAD state
**Accepted.** Fixed or un-jittered retries synchronise into stampedes after an outage. Full jitter spreads load evenly. After 6 attempts a delivery is `DEAD` (kept, visible, re-queueable by an operator) instead of retried forever. Permanent errors (bad address) go straight to `FAILED`.
