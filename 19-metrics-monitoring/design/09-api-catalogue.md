# 09 API catalogue

## metrics-server (port 20900 and 20901 here)

If `API_TOKEN` is set, everything under `/api/` needs `Authorization: Bearer <token>`. Errors are problem details (RFC 9457, `application/problem+json`) with a sentence that says what to do.

| Request | What it does | Errors |
|---|---|---|
| `GET /` | page with graphs, alerts, targets, blocks | |
| `GET /api/v1/query?query=&time=` | a value for one moment; without `time`, now | 400 mistake in the query, 422 too many samples, 503 four queries are running |
| `GET /api/v1/query_range?query=&start=&end=&step=` | a graph; times in seconds, step as `15` or `15s`; at most 11 000 steps | the same |
| `GET /api/v1/labels` | all label names | |
| `GET /api/v1/label/<name>/values` | all values of a label | 404 |
| `POST /api/v1/push?job=&instance=[&time=]` | samples in the text format; each line needs a time, or `time` is given for all | 400, 413 above 8 MB |
| `GET /api/v1/targets` | every target with state, duration, samples and the reason of a failure | |
| `GET /api/v1/rules` | the rules and what is wrong with them | |
| `GET /api/v1/alerts` | alerts that are pending, firing, or ended less than 15 minutes ago | |
| `GET /api/v1/status/store` | head, log, and each block with samples and bytes | |
| `GET /api/v1/status/cardinality` | the ten metrics with the most series, the ten labels with the most values | |
| `GET /metrics` | the server's own metrics | |
| `GET /health/live`, `/health/ready` | process alive; ready for traffic (503 while stopping) | |

### Examples

```
curl -s -G http://127.0.0.1:20900/api/v1/query --data-urlencode 'query=sum by (route) (rate(http_requests_total[1m]))'

printf 'backup_bytes 123\n' | curl -s --data-binary @- \
  "http://127.0.0.1:20900/api/v1/push?job=backup&instance=db1&time=$(date +%s)"
{"status":"success","data":{"stored":1,"duplicate":0,"out_of_order":0,"out_of_bounds":0,"series_limit":0}}
```

The second answer lists what happened to each sample. A push is safe to repeat: the second time the sample is counted as `duplicate`.

### The query language

| Kind | Supported |
|---|---|
| Selectors | `name{a="x", b!="y", c=~"p.*", d!~"q"}`, `[5m]`, `offset 1h` |
| Over a range | `rate`, `increase`, `irate`, `delta`, `avg_`, `min_`, `max_`, `sum_`, `count_`, `last_over_time` |
| Others | `histogram_quantile`, `absent`, `abs`, `time` |
| Over series | `sum`, `avg`, `min`, `max`, `count`, `topk`, `bottomk`, `quantile`, with `by` or `without` |
| Between results | `+ - * / %`, `== != > < >= <=` with `bool`, `and or unless`, with `on` or `ignoring` |

Grafana can use the server as a Prometheus data source when its HTTP method is set to GET.

## alert-router (port 20902)

| Request | What it does | Errors |
|---|---|---|
| `POST /api/v1/alerts` | reports from metrics servers, see document 10 | 400 |
| `GET /api/v1/alerts` | what the router knows, and who reported it | |
| `POST /api/v1/silences` with `{"match":{"alertname":"X"},"minutes":60,"by":"jo","reason":"planned"}` | keeps matching alerts quiet; 201 with the id | 400 without a label, a name, a reason or an end |
| `GET /api/v1/silences`, `DELETE /api/v1/silences/<id>` | list; end one early (204) | 404 |
| `GET /metrics`, `/health/live`, `/health/ready` | as above | |

## demo-shop (port 20903), only for trying things out

| Request | What it does |
|---|---|
| `POST /faults?errorRate=0.3&latencyMs=800&down=true&users=2000&rps=100` | breaks the shop in the chosen way; `?clear` repairs it |
| `GET /fleet/<n>/metrics` | a made-up machine with 500 series |
| `GET /inbox`, `DELETE /inbox`, `POST /inbox/broken?value=true` | the pager: read, empty, put out of order |
