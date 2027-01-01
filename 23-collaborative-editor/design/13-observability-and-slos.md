# Observing the system

## What users feel, as numbers

| Goal | Measured by | Target over 28 days |
|---|---|---|
| Edits get stored | `editor_updates_total{result="failed"}` against all results | 99.9 % at the first attempt |
| Storing is quick | `editor_commit_seconds` | 95 % below 100 ms |
| Documents open | `editor_closed_total{code="1013"}` against `editor_catchups_total` | 99.9 % |
| Others see it soon | Load test, or a pair of robots that type to each other through two servers | 95 % below 200 ms |

The last one cannot be measured by a single server, because the way from server to server is what matters. A pair of robots in production is the honest measure.

99.9 % over 28 days leaves 40 minutes. A database failover of 30 to 60 seconds is paid from that. During it people go on typing, so the goal is about storing and not about working.

## Metrics

| Metric | Says |
|---|---|
| `editor_connections`, `editor_documents_open` | How much this server carries |
| `editor_commit_seconds`, `editor_commit_batch` | Time of a transaction; how many updates share one. A growing batch with a steady time is healthy pressure |
| `editor_updates_total{result}` | `stored`, `not-stored` (repeated or refused), `failed`, `overload` |
| `editor_catchups_total{by}` | `log` or `snapshot`: do returning clients get little or everything? |
| `editor_open_seconds` | Reading snapshot and log |
| `editor_snapshot_bytes`, `editor_snapshot_encode_seconds` | Large documents |
| `editor_snapshots_damaged_total` | Must stay at zero |
| `editor_slow_clients_total`, `editor_flooding_clients_total` | Connections that were cut off |
| `editor_bus_connected`, `editor_bus_failures_total` | Is the short way between servers open? |
| `editor_refused_connections_total` | Handshakes refused because the server is full |
| `editor_closed_total{code}` | Why connections ended |
| `hikaricp_connections_pending` | Waiting for a database connection |

## Alarms

| Alarm | When | First look |
|---|---|---|
| Edits are not stored | More than 1 % `failed` for 5 minutes | [Runbook: database](15-runbooks.md) |
| Storing is slow | 95 % above 250 ms for 10 minutes | Pending database connections, one hot document |
| Damaged snapshot | Any | Keep the row, see the runbook |
| Servers are full | `editor_refused_connections_total` grows for 5 minutes | [Runbook: servers are full](15-runbooks.md) |
| Bus is gone | `editor_bus_connected` is 0 for 5 minutes | Only delay; no need to wake anybody |
| Reconnect storm | `editor_closed_total{code="1012"}` jumps without a roll-out | Are pods killed for memory? |

## Logs

In Compose and Kubernetes logs are JSON in the Elastic Common Schema. They hold document ids, numbers and reasons, never text and never tokens. A normal edit writes no line: at a thousand edits a second a log would cost more than the edit.
