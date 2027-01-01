# Observability and objectives

## Objectives

| Objective | Target | Measured by |
|---|---|---|
| Answers | 99.9 % of valid searches get status 200 in 30 days | status codes at the root |
| Completeness | 99.9 % of answers are not partial | `search_partial_total` over `search_request_seconds_count` |
| Speed | 95 % within 100 ms, 99 % within 250 ms, without the cache | `search_request_seconds{cached="false"}` |
| Freshness | 99 % of changes searchable within 5 s | `search_leaf_lag` stays near 0 |

Completeness is an objective of its own. A root that drops slow shards may have good times, always status 200, and bad answers; whoever watches only these would see nothing.

These are targets for a real installation. What this computer reached is in [14](14-capacity-and-performance.md).

## Metrics (`/actuator/prometheus`)

| Metric | Role | Tells |
|---|---|---|
| `search_request_seconds{cached}` | root | what readers feel; cached and computed answers apart, or the cache hides everything |
| `search_partial_total` | root | answers with a hole |
| `search_hedges_total{result="sent"}`, `{result="won"}` | root | how often a second call was needed, and how often it helped |
| `search_leaf_failures_total` | root | refused, broken or overloaded calls |
| `search_rejected_total` | root | searches turned away because 64 were running |
| `search_replica_in_flight{shard,replica}` | root | one copy much higher than its twin: it is slow |
| `search_leaf_seconds` | leaf | time inside the leaf, including the wait for a place |
| `search_leaf_lag` | leaf | changes in the log that this copy has not taken |
| `search_leaf_segments`, `_pages`, `_bytes` | leaf | does merging keep up; do both copies hold the same |

## Alerts

| Alert | Condition | Why this one |
|---|---|---|
| Answers with holes | partial > 1 % for 5 minutes | readers miss pages without knowing it |
| Slow | 99th percentile > 250 ms for 10 minutes | the objective itself |
| Index stands still | lag > 1000 and rising for 10 minutes | the database or the follower thread |
| A shard on its last copy | one of two copies unreachable for 5 minutes | the next failure is visible to everybody |
| Hedges at their limit | sent ≥ 9 % of calls for 10 minutes | the cure is used all the time, so look for the disease |
| Copies drift apart | page counts of a shard differ by more than 1 % for 10 minutes | one follower is stuck |

## Reading a slow search

1. `tookMs` and `work` in the answer: many `blocksRead` mean an expensive query; few mean waiting.
2. Leaf time against root time: a large difference is the network, JSON, or a queue at the root.
3. One copy slow or all? `search_replica_in_flight` and the 95th percentile in `/v1/status`.
4. `search_leaf_segments` rising: merging does not keep up and every search visits more segments.

Logs are one JSON object per line (`LOGGING_STRUCTURED_FORMAT_CONSOLE=logstash`). They record changes of state (opened, caught up, ranks loaded, database lost), not single searches.
