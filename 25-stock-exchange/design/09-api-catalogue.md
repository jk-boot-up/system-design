# Interfaces

## 1. HTTP, for members and operators

Base: `http://127.0.0.1:21501/api/v1`. Prices and amounts of money are text, such as `"101.25"`. Errors are problem details (RFC 9457) with an additional field `code`.

| Call | Who | What |
|---|---|---|
| `POST /orders` | member | New order. 201 with the outcome; 200 if the `clientOrderId` was used before |
| `PUT /orders/{id}` | member | New price and new open quantity; needs its own new `clientOrderId` |
| `DELETE /orders/{id}` | member | Cancel. Repeating it is harmless |
| `GET /orders/{id}?minSeq=` | member | One order |
| `GET /orders?open=&before=&limit=&minSeq=` | member | Newest first; `before` is the last order id of the page before |
| `GET /account?minSeq=` | member | Money, what of it is reserved, shares |
| `GET /market` | all | Instruments |
| `GET /market/{symbol}/book?depth=` | all | Live book, with the event number it belongs to |
| `GET /market/{symbol}/trades?before=&limit=` | all | Trades |
| `GET /market/{symbol}/candles?interval=1m\|5m\|1h&count=` | all | Candles; spans without a trade are left out |
| `GET /market/{symbol}/stream` | all | Server-sent events `book` and `trades`, at most ten a second |
| `POST /admin/accounts/{account}/deposits` | operator | Money or shares; `reference` makes it repeatable |
| `POST /admin/market/{symbol}/halt` and `/resume` | operator | Stop and continue an instrument |
| `POST /dev/token` | local only | A token for any account |

### An order and its answer

```http
POST /api/v1/orders
Authorization: Bearer 501.member.1900000000.…

{"clientOrderId": 7, "symbol": "QFTHR", "side": "BUY", "type": "LIMIT", "price": "100.02", "quantity": 15}
```

```http
HTTP/1.1 201 Created

{"orderId": 41, "status": "FILLED", "quantity": 15, "filled": 15, "open": 0, "averagePrice": "100.0133", "reason": null,
 "fills": [{"price": "100.01", "quantity": 10}, {"price": "100.02", "quantity": 5}], "repeated": false, "eventSeq": 122}
```

`eventSeq` is the key to reading one's own writes: `GET /account?minSeq=122` waits up to two seconds until the history contains event 122.

### Codes

| Status | Code | What to do |
|---|---|---|
| 400 | `BAD_REQUEST` | Correct the request |
| 401, 403 | `UNAUTHENTICATED`, `FORBIDDEN` | New token; or you may not do this |
| 404 | `UNKNOWN_SYMBOL`, `UNKNOWN_ORDER` | |
| 409 | `HALTED` | Wait until trading resumes, then use a new `clientOrderId` |
| 409 | `IN_FLIGHT` | The same request is under way; wait for its answer |
| 422 | `INSUFFICIENT_FUNDS`, `INSUFFICIENT_SHARES`, `PRICE_BAND`, `WOULD_CROSS`, `CANNOT_FILL`, `TOO_LARGE` | A rule said no. Nothing changed |
| 503 | `OUTCOME_UNKNOWN` | Send the same request with the **same** `clientOrderId` again |
| 503 | `HISTORY_LATE`, `HISTORY_UNAVAILABLE` | Trading goes on; ask again later |
| 503 | `BOOK_FULL`, `TOO_MANY_STREAMS` | A limit is reached |

## 2. Binary, for the gateway and for members with their own line

TCP, little-endian, fixed sizes. First the caller sends 64 bytes:

| Byte | Field |
|---|---|
| 0 | `0x4A4B5845` |
| 4 | role: 1 orders of one account, 2 gateway, 3 feed, 4 standby |
| 8 | account (role 1) |
| 16 | first event wanted (role 3); last command known (role 4) |
| 24 | epoch of that command in the high half (role 4) |
| 32 | milliseconds since 1970; accepted within 30 seconds |
| 40 | the first 24 bytes of HMAC-SHA-256 over bytes 0 to 39 with the shared secret |

The answer is one event record: `WELCOME` (30) with the epoch and the newest visible event, or `REFUSED` (31) with `NOT_PRIMARY` or `BAD_LOGIN`. Then:

- Roles 1 and 2 send [commands of 64 bytes](04-database-design.md). Role 1 may use new, cancel and replace for its own account; anything else closes the connection.
- Role 1 receives the events of its own orders. In trades, the other side is set to zero.
- Role 2 receives nothing; it reads the answers from a feed.
- Role 3 receives all events from the wanted number on, without end.

A second login with role 1 for the same account closes the first one.

## 3. Admin port of an engine

| Call | Answer |
|---|---|
| `GET /health/live` | 200, unless the node has failed |
| `GET /health/ready` | 200 for an open primary, or a standby that hears its primary |
| `GET /state` | Role, epoch, last, durable and committed command, newest digest |
| `GET /metrics` | Prometheus text |
| `POST /snapshot` | Writes a snapshot on the primary. Needs the machine secret as bearer token. Trading stands still meanwhile |
