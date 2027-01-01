# Observability and service levels

## Service level objectives
| Indicator | Objective | Measured by |
|---|---|---|
| Calls that are answered with 200, over all nodes | 99.99 % in 30 days: at most 4.3 minutes of complete failure | Load balancer |
| Calls for up to 100 identifiers that take less than 5 ms inside the data centre | 99 % | Histogram of the load balancer |
| Duplicates | None, ever | Primary keys of the tables that store identifiers |

The service cannot count its own duplicates: it remembers nothing. The unique index of the *callers* is the detector. A unique violation on an identifier column that is not
explained by a repeated write is therefore an incident of this system, and callers should report it.

## Metrics
Names as Prometheus shows them:

| Metric | Meaning | Look at it when |
|---|---|---|
| `ids_issued_total{kind}` | Identifiers given out | Planning |
| `ids_refused_total{reason}` | Refused calls: `clock-behind`, `window-ended`, `no-worker`, `no-range` | Always; the reason names the cause |
| `ids_window_remaining_ms` | Reserved identifier time that lies ahead | It should move between 50,000 and 60,000 |
| `ids_clock_offset_ms` | Clock of the node minus clock of the database | It should be within ±20 |
| `ids_worker` | Worker number, -1 for none | Finding the node behind an identifier |
| `ids_lease_steps_total{outcome}` | `acquired`, `renewed`, `lost_and_replaced`, `none_free`, `store_unreachable` | A renewal fails |
| `ids_series_remaining{series}` | Numbers left without the database | An outage of the database |
| `http_server_requests_seconds` | Calls by path and status | Latency |

## Alerts
| Alert | Condition | Why this and not another |
|---|---|---|
| Window runs out | `ids_window_remaining_ms < 30000` for 10 s | Fires 30 seconds before the first caller notices anything |
| All nodes refuse | Refused calls above 1 % of all calls for 1 minute | Users are affected; wake somebody |
| Clock is wrong | `abs(ids_clock_offset_ms) > 40` for 5 minutes | Close to the drift budget of 50 ms; the machine needs care in the daytime |
| No number free | `ids_lease_steps_total{outcome="none_free"}` grows | More than 1024 processes in a minute: something restarts without end |
| Worker number lost | `outcome="lost_and_replaced"` grows | Harmless once; often means that nodes freeze |

"Renewal failed" alone is not an alert: five may fail before anybody notices.

## Logs
One JSON object in a line (Elastic Common Schema). The normal case writes nothing: with a million identifiers a second, a line for each would be the main work of the node. Lines are written
when a worker number is acquired, lost or not available, and when the database does not answer.

## An identifier is its own trace
`GET /v1/ids/{id}` gives the time and the worker of any identifier in any table, years later. With the log line "lease acquired" of that time you know the process that made it.
