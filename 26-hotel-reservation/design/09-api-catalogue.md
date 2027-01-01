# API catalogue

Base path `/api/v1`. JSON in and out. Dates are `YYYY-MM-DD` in the hotel's calendar, instants are UTC. Money is a whole number of cents.
Authenticated calls send `Authorization: Bearer <token>`. Unknown fields are refused.

## Guests

| Call | Token | Success | Refusals |
|---|---|---|---|
| `GET /search?city&checkIn&checkOut&guests&rooms` | no | 200 | 400 `INVALID_STAY`, `STAY_TOO_LONG`, `INVALID_GUESTS`; 503 `SEARCH_BUSY` |
| `GET /hotels/{id}` | no | 200, with the hotel's own `today` | 404 |
| `GET /room-types/{id}/nights?from&to` | no | 200, rooms left and price, up to 62 nights | 400, 404 |
| `POST /reservations` + `Idempotency-Key` | guest | 201 new, 200 repeated (`Idempotent-Replay: true`) | 409 `SOLD_OUT` with `fullNights`, `TOO_MANY_HOLDS`; 422 `IDEMPOTENCY_KEY_REUSED`; 404 `NOT_ON_SALE`; 503 `BUSY` |
| `GET /reservations`, `GET /reservations/{id}` | guest | 200 | 404, also for somebody else's |
| `POST /reservations/{id}/confirm` | guest | 200 paid; 202 not answered yet, `Retry-After: 5` | 402 `PAYMENT_DECLINED`; 410 `HOLD_EXPIRED`; 409 `NOT_PAYABLE` |
| `POST /reservations/{id}/cancel` | guest | 200, also when repeated | 409 `PAYMENT_RUNNING`, `TOO_LATE` |

### Hold

```json
POST /api/v1/reservations
Idempotency-Key: 5f0c1a52-…

{ "roomTypeId": 17, "checkIn": "2027-05-14", "checkOut": "2027-05-17", "rooms": 1, "guests": 2, "plan": "FLEX" }
```

```json
201 Created
{ "id": "0b6f…", "status": "HELD", "totalCents": 40800, "currency": "EUR",
  "freeCancellationUntil": "2027-05-12T13:00:00Z", "expiresAt": "2027-03-01T10:10:00Z", … }
```

### A refusal

Every error is `application/problem+json` (RFC 9457) with a `code` that does not change between releases.

```json
409 Conflict
{ "title": "SOLD_OUT", "status": 409, "detail": "not enough rooms on every night of this stay",
  "code": "SOLD_OUT", "fullNights": ["2027-05-15"] }
```

## Hotel staff (role `STAFF`, otherwise 403)

| Call | What it does |
|---|---|
| `POST /staff/hotels` | New hotel; `zone` must be a name such as `Europe/Berlin` |
| `POST /staff/hotels/{id}/room-types` | New room type; opens its nights |
| `PUT /staff/room-types/{id}/nights` | Rooms, overbooking and price for a range; 409 `ALREADY_SOLD` if the new limit is below what is taken |
| `GET /staff/room-types/{id}/nights?from&to` | The counters: total, sellLimit, held, sold |
| `GET /staff/room-types/{id}/room-plan?from&to` | Preview of rooms, and who would be walked if everybody came |
| `POST /staff/reservations/{id}/check-in` | `CHECKED_IN` with room numbers, or `WALKED` |
| `POST /staff/reservations/{id}/check-out` | `CHECKED_OUT`; later nights are freed |
| `GET /staff/overbooking-advice?rooms&showRate&emptyCost&walkCost` | The cheapest limit |
| `GET /staff/consistency` | Counters against reservations |

## Development only (`HOTEL_DEV_MODE=true`)

`POST /dev/token` gives a token for any name and role. `POST /dev/race` runs a race: `{"strategy":"UNPROTECTED","rooms":3,"racers":100,"nights":1}`.

## Payment simulator (port 21690)

`POST /charges`, `GET /charges/{key}`, `POST /charges/{key}/void`, `POST /charges/{key}/refund`, `GET /balance`. Card tokens: `pay_ok`, `pay_declined`, `pay_slow` (charged, but the answer comes after
the caller has given up).

## Why 202 and not an error

After a lost answer an error message would invite the guest to pay again. `202` says: we have your request, ask again. `GET` is then the only thing the client repeats.
