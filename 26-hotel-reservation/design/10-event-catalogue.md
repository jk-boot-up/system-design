# Event catalogue

Events travel on the Redis stream `hotel.events`. Each entry has `eventId`, `type` and `payload` (JSON).

| Type | When | Read by |
|---|---|---|
| `ReservationConfirmed` | The payment was approved | Mailer |
| `ReservationCancelled` | The guest cancelled a paid stay | Mailer |
| `GuestWalked` | Arrival, but no room | Mailer |
| `GuestDidNotArrive` | The night audit found a no-show | Mailer |

All have the same payload:

```json
{ "reservationId": "0b6f…", "guest": "anna", "hotelId": 4, "roomTypeId": 17,
  "checkIn": "2027-05-14", "checkOut": "2027-05-17", "rooms": 1, "totalCents": 40800, "currency": "EUR" }
```

## Promises

- **Never an event without a change, never a change without an event.** The event is a row in the same transaction.
- **At least once.** A reader must recognise a repeated `eventId`. The mailer uses it as a primary key.
- **In order for one reservation.** Two changes of a reservation wait for the same row lock, so their events get rising ids, and only one relay sends at a time.
- **New types may appear.** A reader skips what it does not know. New fields may appear in a payload; none disappears without a new type name.

Holds and expiries send no events: they are many, and nobody outside needs them.

## Why a Redis stream

A few events a second do not need a Kafka cluster with its memory. The stream keeps about 100,000 entries. The outbox keeps the rows after sending, so a lost stream can be filled again
from the table by setting `published_at` to null. With several teams reading, or with replays over months, Kafka would be the better choice; only `EventRelay` would change.
