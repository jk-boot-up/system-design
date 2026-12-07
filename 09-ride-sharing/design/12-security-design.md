# 12 Security design
| Threat | Control | Residual risk |
|---|---|---|
| Seeing someone else's trip | participants only: 403 `NOT_YOUR_TRIP` | – |
| Acting as a driver or rider | bearer tokens; driver-only calls check the trip's `driver_id` | identity is a stand-in (dev tokens behind a flag): replace with OIDC; no separate driver/rider roles yet (open) |
| Fake locations (spoofing, ghost drivers) | coordinates validated; a busy driver is never advertised | no GPS plausibility checks (speed, jumps), no device attestation (open) |
| Double booking | database unique indexes, not application checks | – |
| Location privacy | positions only in Redis with a 2-minute TTL; trip pickup/dropoff stored with the trip | define retention for trip history; do not log coordinates |
| Request flooding | per-user limits should sit at the edge (project 02) | `ACTIVE_TRIP_EXISTS` already blocks request spam per rider |
| Payment fraud | no payments in scope | – |
