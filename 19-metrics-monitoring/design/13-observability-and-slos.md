# 13 Observability and service levels

## Who watches the watcher

1. **Itself.** `/metrics` is scraped like any other target.
2. **Its twin.** Each server scrapes the other. When one dies, the other fires `TargetDown`.
3. **Somebody outside.** The rule `Watchdog` always fires. The router passes it on to a heartbeat service in another house. When the heartbeat stops, that service calls. This is the only check that notices when everything is dead.

## The metrics that matter

| Metric | Question | Worry when |
|---|---|---|
| `store_head_series` | how full is the memory? | above 80 % of `maxSeries` |
| `store_samples_appended_total` | do samples arrive? | its rate falls suddenly |
| `store_samples_refused_total{reason}` | what is refused, and why? | `series_limit` or `out_of_order` grow |
| `scrape_seconds` | how long do targets take? | p99 near the timeout |
| `query_duration_seconds`, `queries_total{result}` | are viewers served? | p95 above 1 s; `rejected` grows |
| `rule_round_seconds` | are rules in time? | longer than the rule interval |
| `maintenance_seconds`, `background_failures_total{task}` | does the background work? | any failure of `maintenance` |
| `store_wal_bytes` | is the log shortened? | grows for more than three hours |
| `alert_router_failures_total`, `router_delivery_failures_total` | do alerts get through? | any growth over minutes |
| `corrupt_reads_total` | is a disk lying? | above zero |

Useful questions:

```
sum(rate(store_samples_appended_total[1m]))
histogram_quantile(0.95, sum by (le) (rate(query_duration_seconds_bucket[5m])))
sum by (job) (up) / count by (job) (up)
topk(5, scrape_samples_scraped)
```

## Service levels

| Promise | Measured by | Goal in 30 days |
|---|---|---|
| Scrapes are stored | share of `up` samples present in at least one server | 99.9 % |
| Alerts arrive | a test alert every hour, from condition to message under 3 minutes | 99.9 % |
| Graphs are quick | share of queries under 1 s | 99 % |

99.9 % in 30 days leaves 43 minutes. One server restarting for two minutes does not touch the first two promises, because the twin goes on. It touches only those viewers who are on that server.

These are goals for a real installation. Nothing here has run for 30 days, so no result is claimed.

## Logs

One JSON object a line. Important events: `store_open` (records replayed, bytes dropped), `started`, `background_task_failed`, `corrupt_block`, and in the router `notified` and `delivery_failed` with the key of the message. A scrape that fails is not logged: the reason stands in `/api/v1/targets`, and the metric `up` keeps the history. A log line per scrape would be half a million lines an hour.

## Alerts about the monitoring

`deploy/k8s/base/metrics.yaml` holds `TargetDown`, `SeriesNearLimit` and `Watchdog`. Good candidates to add: rate of `background_failures_total` above zero for 15 minutes, and rate of `store_samples_refused_total{reason="series_limit"}` above zero.
