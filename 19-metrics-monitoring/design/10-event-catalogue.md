# 10 Messages between the services

There is no message broker. Three messages travel over HTTP, and each can be repeated without harm.

## Metrics, from a target to a server

`GET /metrics` with the text format, version 0.0.4:

```
# TYPE http_requests_total counter
http_requests_total{route="/cart",code="200"} 1027
```

Times in the text are ignored for scrapes; all samples get the time of the scrape. A repeat is impossible, because the server asks.

## Alert report, from a server to the router

`POST /api/v1/alerts`, an array:

```json
[{"labels": {"alertname": "HighErrorRate", "job": "shop", "severity": "page", "replica": "a"},
  "annotations": {"summary": "0.3121 of all requests to shop fail"},
  "startsAt": "2027-01-01T03:00:10Z", "endsAt": "2027-01-01T03:00:30Z"}]
```

- Identity: all labels without `replica`.
- A firing alert is sent again every `resend`, with `endsAt` four times `resend` ahead. An ended one has its real end there.
- If the router does not answer with 2xx, the same alerts are due again in the next round.

## Notification, from the router to a receiver

`POST` to the address of the receiver, with the header `Idempotency-Key`:

```json
{"key": "page{alertname=HighErrorRate, job=shop}#1798772400000-5f1c", "receiver": "page", "status": "firing",
 "groupLabels": {"alertname": "HighErrorRate", "job": "shop"},
 "firing": [{"labels": {}, "annotations": {}, "startsAt": 1798772410000}], "resolved": [], "silenced": 0}
```

- At least once. The key is the same at every attempt with the same content, and after a restart. A receiver that remembers keys shows each message once; the demo inbox does.
- `status` is `resolved` when no alert of the group fires any more.
- `silenced` says how many alerts of the group were held back, so that nobody believes the list to be complete.
