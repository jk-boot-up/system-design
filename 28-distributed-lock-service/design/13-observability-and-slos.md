# 13 Observability and service levels

## Service levels

| Promise | Measured by | Goal over 30 days | Room for error |
|---|---|---|---|
| The service decides | Share of requests without `503` and `421` that remain after the client's repetitions; from outside, a probe that takes and releases a lock every 5 s | 99.99 % | 4.3 minutes |
| It decides quickly | `locks_acquire_seconds`, requests that do not wait | 99 % within 50 ms | |
| It is never wrong | Two holders, or a token that does not grow | 100 % | none; every case is examined |

4.3 minutes a month are about 100 changes of leader of 2.5 seconds. Planned restarts hand over the leadership and use almost nothing of it.

The third line cannot be watched from inside, because a service that is wrong does not know it. The protected stores can tell: a write that was refused as
too old is worth a count in *their* metrics. A few are normal, after pauses. Many mean that leases are too short.

## Metrics of a node

| Metric | Meaning | Worry when |
|---|---|---|
| `locks_is_leader` | 1 on the leader | the sum over all nodes is not 1 for 10 s |
| `locks_has_leader` | 1 if this node knows one | 0 on a majority for 5 s |
| `locks_term` | Present term | it grows more than twice an hour |
| `locks_disk_sync_seconds` | Time for one write to the disk | p99 above 100 ms: heartbeats are in danger |
| `locks_follower_lag_max` | Entries that the slowest follower lacks | it grows for a minute |
| `locks_commit_index`, `locks_applied_index` | Positions in the log | the applied one stays behind |
| `locks_loop_queue` | Work waiting for the thread | above 1,000 for some seconds |
| `locks_requests_total{operation,result}` | Requests by result | `outcome-unknown` without a change of leader |
| `locks_acquire_seconds`, `locks_release_seconds`, `locks_keepalive_seconds`, `locks_read_seconds` | Duration | above the goal |
| `locks_sessions`, `locks_held`, `locks_waiting` | Size of the table | near the limits |
| `locks_sessions_expired` | Leases that ended without a goodbye | a jump: clients crash or are cut off |
| `locks_peer_messages_dropped` | Messages thrown away because a connection was full | it grows steadily |

## Alarms that wake somebody

1. **No leader for 10 seconds.** Everybody who needs a lock stands still. → [runbook](15-runbooks.md)
2. **Only three of five nodes are up.** Everything still works, and the next failure stops it.
3. **p99 of the disk writes over 200 ms for 5 minutes.** The next step is a change of leader, and then another.

One missing node, a slow follower or many waiting clients are a message for the morning.

## Logs

One line of JSON per event, on standard output: start, stop, every change of role with its term, every stranger at the port between nodes, every failed request
of the kind `internal`. Requests are not logged; that is what the counters are for.

```json
{"time":"…","level":"INFO","node":2,"message":"role changed","role":"LEADER","term":4,"leader":2}
```

To reconstruct an incident, put the lines "role changed" of all nodes in order of their *terms*. The clocks of the machines may disagree; the terms do not.
