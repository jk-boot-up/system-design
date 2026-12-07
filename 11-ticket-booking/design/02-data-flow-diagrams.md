# 02 Data flow diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams.light.svg">
</picture>
| Data | Where | Lifetime |
|---|---|---|
| events, seats (state, hold, expiry), holds, bookings | PostgreSQL | permanent; the seat row is the lock and the truth |
| waiting-room ticket counter, admitted counter, passes | Redis | event duration / 10 min per pass |
| payment | provider, keyed by `holdId:token` | idempotent: retries charge once |
