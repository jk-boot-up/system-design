# 0003 Presence as expiring entries
**Accepted.** Tracking "online" by connect/disconnect events breaks when a node crashes (no disconnect ever arrives). Each connection is a sorted-set entry with an expiry refreshed by heartbeats; a crash is cleaned up by time alone. Cost: up to one TTL (40 s) of staleness after a crash. Per-user, not per-connection: a user is online if any device is.
