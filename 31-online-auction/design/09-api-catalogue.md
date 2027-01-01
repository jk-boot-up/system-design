# 09 API catalogue

JSON over HTTP. Amounts are cents. Times are UTC. Errors are problem details (RFC 9457) with a stable `code`.

| Method and path | Who | What |
|---|---|---|
| `POST /v1/auctions` | Seller | Create. Needs `Idempotency-Key` |
| `GET /v1/auctions?limit=20` | Everyone | Open auctions, those that end soon first |
| `GET /v1/auctions/{id}` | Everyone | One auction. With a token also `youLead`, and `yourMaximum` for the leader |
| `POST /v1/auctions/{id}/bids` | Bidder | Bid. Needs `Idempotency-Key` |
| `GET /v1/auctions/{id}/bids?before=&limit=50` | Everyone | History, newest first, with aliases |
| `GET /v1/auctions/{id}/live` | Everyone | Server-sent events |
| `POST /v1/auctions/{id}/cancel` | Seller | While there is no bid |
| `GET /v1/me/notices` | Signed in | Outbid, won, sold, not sold |
| `POST /v1/me/notices/read` | Signed in | Mark all as read |
| `POST /v1/dev/tokens` | Local only | A token for any name; 403 unless switched on |

`Authorization: Bearer <token>` says who is asking. `Idempotency-Key` has 8 to 64 letters, digits, `-` or `_`. The client makes a new one per bid and uses it again for each retry of that bid.

## Bid

```http
POST /v1/auctions/42/bids
Authorization: Bearer chen.1796680000.kX…
Idempotency-Key: 5b0c6f0e-93f4-4a53-8d0f-4b1a1e6f2c11

{"maxAmount": 20000}
```

```json
{"outcome": "LEADING", "leading": true, "seq": 3, "price": 12500, "minimumBid": 13000, "endsAt": "2026-12-07T12:00:00Z", "replayed": false}
```

| Status | Meaning |
|---|---|
| 201 | Counted. `outcome` is `LEADING`, `OUTBID_AT_ONCE` or `MAX_RAISED` |
| 200 | This key was counted before; the first answer again, `replayed` is `true` |
| 409 | Refused. `code` is `TOO_LOW`, `MAX_NOT_RAISED`, `NOT_STARTED` or `ENDED` |
| 403 | `OWN_AUCTION` |
| 400 / 401 / 404 | Invalid request, no valid token, no such auction |
| 422 `KEY_REUSED` | The key belongs to a bid with another amount |
| 503 `BUSY` | Too many bids wait for this auction. Nothing was recorded |
| 503 `OUTCOME_UNKNOWN` | It may or may not count. Send it again with the **same** key |

```json
{"type": "about:blank", "title": "Bid refused", "status": 409, "detail": "The bid must be at least 13000.", "code": "TOO_LOW", "price": 12500, "minimumBid": 13000, "seq": 3}
```

`OUTBID_AT_ONCE` is a success and not an error: the bid is binding and moved the price. An unknown field is refused, so a client that sends its own time learns at once that it is of no use.

## Create

```json
{"title": "Brass telescope", "startPrice": 5000, "reservePrice": 9000, "startsAt": "2026-12-07T10:00:00Z", "durationSeconds": 86400}
```

`reservePrice` and `startsAt` can be left out. The answer never contains the reserve, only `reserveMet`.

## Live

```text
retry: 2000
event: clock
data: {"serverTime":"2026-12-07T11:59:41.120Z"}

id: 3
event: price
data: {"id":42,"seq":3,"status":"OPEN","price":12500,"minimumBid":13000,"leader":"Bidder 7A31C2","bidCount":3,"endsAt":"2026-12-07T12:00:00Z","extensions":0,"reserveMet":true}
```

The last event is `ended`; after it the server closes the stream and the page should not connect again. `clock` is repeated every 15 s when nothing else happens. A node that has 5,000 viewers answers 503 `TOO_MANY_VIEWERS`.

## Settlement service (internal)

| Method and path | What |
|---|---|
| `POST /internal/v1/settlements` | An order. 201 new, 200 known, 401 bad signature, 409 other content for the same auction |
| `GET /internal/v1/settlements/{auctionId}` | State, attempts, charge |

`X-Handover-Signature` is the HMAC-SHA256 of `X-Handover-Time`, a dot and the body, in hex. Orders older than five minutes are refused; the relay signs each attempt anew.
