# 09 API catalogue (`/api/v1`)
Errors are RFC 9457 problem JSON with `code`. Bearer token on everything except reads of events/seats and `dev/token`.
| Method and path | Result |
|---|---|
| `POST /dev/token` `{userId}` | token (only when `booking.dev-tokens=true`) |
| `POST /events` `{name, rows, seatsPerRow, priceCents, waitingRoom?, admitPerSecond?, holdSeconds?}` | 201 event (admin only; 403 `NOT_ADMIN`, 400 `INVALID_*`) |
| `GET /events/{id}` | `{…, available, held, sold}` |
| `GET /events/{id}/seats` | `[{seatId, status, priceCents}]` (≤ 1 s stale) |
| `POST /events/{id}/waiting-room` · `GET` | `{ticket, position, admitted}`; 409 `NO_WAITING_ROOM` |
| `POST /events/{id}/holds` `{seats:[…]}` | 201 hold `{id, seats, totalCents, expiresAt, secondsLeft}`; 409 `SEATS_UNAVAILABLE` (lists them), 409 `ALREADY_HAS_HOLD`, 403 `NOT_ADMITTED`, 404 `UNKNOWN_SEAT`, 400 `TOO_MANY_SEATS`/`DUPLICATE_SEATS`/`INVALID_SEAT` |
| `GET /holds/{id}` | hold |
| `DELETE /holds/{id}` | 204; 409 `PAYMENT_IN_PROGRESS` |
| `POST /holds/{id}/confirm` `{paymentToken}` | 201 booking, 200 if already confirmed; 402 `PAYMENT_DECLINED`; 410 `HOLD_EXPIRED`; 409 `PAYMENT_IN_PROGRESS` |
| `GET /bookings` · `GET /bookings/{id}` | caller's bookings |
Simulated payment tokens: `pay_*` approved, `pay_declined` declined.
