# 13 Observability and goals

## Goals
| Goal (service level objective, SLO) | Measured with | Budget |
|---|---|---|
| 99.99 % of product reads are answered (not 5xx) | HTTP status of `catalog-api` | 4 minutes per month |
| 99 % of product reads in under 50 ms, misses included | `http_server_requests_seconds` | 1 % |
| 99 % of cache commands in under 1 ms inside the node | `cache_command_seconds` | 1 % |
| Hit ratio at least 90 % over 10 minutes | `cache_hits_total`, `cache_misses_total` | Below: a ticket, below 80 %: look now |
| 99.9 % of changes visible everywhere in 3 seconds | `catalog_invalidations_pending` stays near changes per second × 2 | |

The first goal is about the application on purpose. The cache may be down while nobody notices; that is what it was built for.

## What to look at
| Question | Metric | Healthy |
|---|---|---|
| Does the cache do its work? | hits / (hits + misses) | Above 0.9 |
| Is the memory large enough? | `cache_evictions_total` against `cache_expirations_total` | Many evictions with a falling hit ratio: too small |
| Do stampedes happen? | `cache_lease_waits_total`; `catalog_cache_answers_total{source="waited"}` | Small spikes. Each wait is a query that did not happen |
| Do slow readers meet writers? | `cache_lease_refusals_total` | Near 0, but not 0: each one is an old value that was stopped |
| Is one key too hot? | `cache_hot_keys`, `/cluster`, one node with more commands than the others | |
| Are the copies good? | `cache_copies_failed_total`, `cache_deletes_unconfirmed_total` | Flat |
| Does everybody agree? | `cache_map_epoch` equal on all nodes; `cache_serving` = 1 | |
| Is the database protected? | `catalog_cache_rejected_loads_total`, `source="direct"` | 0 |

Watch the **miss** ratio in absolute numbers too. From 98 % to 96 % hits looks harmless and doubles the queries.

## Alerts
In `deploy/observability/alerts.yaml`; each one names its runbook. Four of the seven wake somebody up: a node that does not serve, maps that differ for a minute, notes that pile up, and loads that are refused. A single dead node is a ticket, not a page: the cluster has repaired itself before a person has found the laptop.

## Logs
One JSON object per line. The node logs changes, not requests: at 40,000 commands per second a line for each would be the largest load on the machine. To see single requests, use `HOTKEYS`, the histogram, or `redis-cli MONITOR`-like tools on the client side; the node has no such command on purpose, since it would halve its speed.

## Traces
The library is the right place for a span per cache call, because only it knows whether an answer came from the near cache, the owner or the copy. Not built. `X-Cache` on each response gives the same answer for one request by hand.
