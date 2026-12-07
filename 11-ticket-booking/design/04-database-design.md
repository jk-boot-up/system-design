# 04 Database design
| Table | Purpose | Key points |
|---|---|---|
| `events` | name, `hold_seconds`, `waiting_room`, `admit_per_second` | |
| `seats` | one row per seat: `status`, `hold_id`, `hold_expires_at`, `booking_id`, `price_cents` | PK `(event_id, seat_id)`; CHECK ties status to the columns it requires (HELD needs a hold and expiry, SOLD needs a booking, AVAILABLE has neither): the database refuses an impossible seat |
| `holds` | buyer's reservation: `status`, `seats text[]`, `total_cents`, `expires_at` | partial unique `(event_id, user_id) WHERE status IN ('ACTIVE','PAYING')`: one live hold per buyer; partial index on `expires_at` for the sweeper |
| `bookings` | the sale: `hold_id UNIQUE`, `seats`, `payment_ref` | `UNIQUE(hold_id)` makes confirm idempotent at the data level |

Indexes: `seats_hold (hold_id)` to find a hold's seats, `seats_expiring (hold_expires_at) WHERE status='HELD'`, `bookings_user`.
Why `seats text[]` on holds and bookings: they are read as a unit and never queried by seat; the truth per seat is the `seats` table.
Size: 20 000 seats ≈ 2 MB; a sold-out event writes ~20 000 seat updates ×3 (hold, sell, plus expiry churn).
