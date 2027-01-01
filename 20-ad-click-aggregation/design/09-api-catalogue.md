# 09 API catalogue

All errors are `application/problem+json` documents (RFC 9457) with `status`, `title` and `detail`. Times are UTC in ISO 8601; amounts are whole millionths of a dollar ("micros").

## click-collector, port 21080

### `GET /c/{token}`

The link behind an ad on a web page. No login; the signature in the token is the permission.

| Answer | When |
|---|---|
| `302` with `Location` and `Cache-Control: no-store` | always, for a genuine token, also for an old or a used one: the person wants to see the shop. Whether the click is billed is decided later |
| `400` | the token was not signed by us |
| `500` | neither Kafka nor the disk could take the click |

The cookie `did` is read as the device id if the page sets it. Without it, address and browser together stand in for the device.

### `POST /v1/clicks`

For apps and partners. Header `X-Api-Key`. At most 500 clicks in a group.

```json
{"clicks": [{"token": "…", "clickedAt": 1769853600000, "deviceId": "a1", "ip": "203.0.113.7", "userAgent": "ShopApp/2.0"}]}
```

| Answer | When |
|---|---|
| `202` `{"accepted": 2, "refused": [{"index": 1, "reason": "BAD_TOKEN"}]}` | the accepted clicks are stored on all in-sync replicas. Reasons: `BAD_TOKEN`, `INCOMPLETE` |
| `400`, `401` | empty, too large or unreadable group; unknown key |
| `503` with `Retry-After: 5` | not all clicks are stored. Send the same group again |

**Idempotency.** The id of the impression inside the token is the key. Sending a group again never bills twice.

### `POST /v1/dev/impressions`

`{"adId": "acme.shoes", "priceMicros": 250000, "count": 3, "shownMsAgo": 3000}` returns signed tokens. It plays the ad server on a developer's computer and exists only when `DEV_IMPRESSIONS=true`.

## report-api, port 21081

Header `X-Api-Key` for every call. A key belongs to an advertiser, who sees the ads that begin with its name, or to an operator, who sees all. Something that belongs to others is
answered with `404`, like something that does not exist.

| Call | Answer |
|---|---|
| `GET /v1/ads/{adId}/clicks?from&to&step=minute\|hour` | `{"adId", "finalUpTo", "points": [{"start", "clicks", "spendMicros", "isFinal", "source"}]}`; `source` is `STREAM`, `REPLAY` or `MIXED`. Minutes without clicks are left out |
| `GET /v1/ads/{adId}/bill?from&to` | clicks and amount; `409` with `finalUpTo` while the range is not final |
| `GET /v1/ads/{adId}/rejections?from&to` | clicks that are not billed, by reason |
| `GET /v1/top?from&to&limit` | the ads with the most clicks |
| `GET /v1/freshness` | `finalUpTo`, how many seconds that is behind; for operators also every partition with its owner and epoch |
| `GET /v1/replays?limit` | operators: the runs, newest first, with clicks before and after |
| `GET /v1/replays/{runId}/differences?limit` | operators: stream and replay side by side for each ad that differs |

Limits: whole minutes or hours, 2 days in minutes, 93 days in hours, 1,000 rows. A question is stopped by the database after 5 seconds.

```bash
curl -s -H 'X-Api-Key: local-acme-key-0001' \
  'http://127.0.0.1:21081/v1/ads/acme.shoes/bill?from=2026-01-31T10:00:00Z&to=2026-01-31T11:00:00Z'
```

## click-aggregator, ports 21082 and 21083

For operators only; no access from outside. `GET /health/live`, `GET /health/ready`, `GET /metrics` (Prometheus text), `GET /hot` (the estimated clicks per second of the hottest ads of this worker, from the sketch).

Command line of the same image:

```
replay (--last-minutes N | --from T --to T) [--reason text] [--max-change 0.2] [--ads-per-device 50] [--force]
```

Exit codes: 0 published, 2 refused, 3 held.
