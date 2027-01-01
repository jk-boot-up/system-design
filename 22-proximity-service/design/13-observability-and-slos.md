# Observability and service levels

SLO stands for service level objective: a promise about quality that is measured all the time.

## Promises

| What people notice | Objective over 30 days | Measured by |
|---|---|---|
| Searches are answered | 99.95 % without a 5xx | `http_server_requests_seconds_count` by status |
| Searches are quick | 99 % under 50 ms in the node | `places_search_seconds` |
| New places appear | 99 % of the time the index is younger than 5 s | `places_index_age_seconds` |
| Friends are up to date | 99 % of sights under 500 ms from the publishing node to the outbox | `friends_delivery_delay_seconds` |
| The live view works | 99.9 % of positions are taken | `friends_updates_total{result="failed"}` against all |

99.95 % leaves 0.0005 × 30 × 24 × 60 = 21.6 minutes a month. When half of it is used, releases stop until the cause is known.

## Metrics of this system

| Metric | Meaning | Worry when |
|---|---|---|
| `places_index_size` | Places in this node's index | Nodes differ by more than the changes of a few seconds |
| `places_index_age_seconds` | Time since the last successful poll | Over 60 |
| `places_index_changes_total` | Changes applied | Zero for an hour in the daytime |
| `places_index_feed_failures_total` | Polls that failed | Rising |
| `places_search_checked` | Distances computed for each search | The average doubles: the index does not fit the questions any more |
| `places_details_total{result}` | Names from the cache and from the database | Hit rate falls suddenly: the cache was emptied |
| `places_details_cache_failures_total` | Redis did not answer in 100 ms | Rising |
| `friends_connections`, `friends_channels` | Open connections, joined channels on this node | Uneven between nodes |
| `friends_updates_total{result}` | `published`, `stopped` by the gate, `late`, `failed` | `failed` over 0.1 % |
| `friends_sights_total` | Messages for phones | Compare with `published`: that is the fan-out |
| `friends_sights_conflated_total` | Messages replaced before they were sent | Over 5 % of the sights: receivers or nodes too slow |

`places_search_checked` is the most useful one. Time depends on the machine and the neighbours; the number of places checked depends only on the index and the questions.

```bash
curl -s http://localhost:21200/actuator/prometheus | grep -E '^places_(index|search|details)'
curl -s http://localhost:21210/actuator/prometheus | grep -E '^friends_'
```

## Alarms

| Alarm | Condition | Wakes somebody? | Runbook |
|---|---|---|---|
| Searches fail | More than 1 % 5xx for 5 minutes | yes | [Searches fail](15-runbooks.md#searches-fail-or-are-slow) |
| Index old | Age over 60 s on any node for 2 minutes | yes when all nodes, otherwise in the morning | [Index is old](15-runbooks.md#the-index-is-old) |
| Nodes disagree | Sizes differ by more than 0.1 % for 10 minutes | morning | [Nodes disagree](15-runbooks.md#two-nodes-give-different-answers) |
| Live view down | More than 5 % of positions fail for 2 minutes | yes | [Friends do not move](15-runbooks.md#friends-do-not-move) |
| Old write transaction | Older than 60 s in PostgreSQL | morning | [Index is old](15-runbooks.md#the-index-is-old) |

The age of the index cannot see a long transaction: polls succeed, but the horizon stands still. That is why the last alarm looks at the database itself.

## Logs

One JSON object for each line (Elastic Common Schema), switchable with `LOG_FORMAT`. Events, not requests: index loaded, feed failed, cache failed, connections closed. No positions and no user names.
