# Runbooks

`psql` below means `docker compose -f deploy/compose/compose.yaml exec postgres psql -U hotel` on this computer.

## The counters are wrong

*Alert InventoryDrift.* This should never happen. Treat it as a bug, not as noise.

1. See which nights: `GET /api/v1/staff/consistency`. Each line shows the counter and what the reservations add up to.
2. Was somebody in the database by hand? That is the usual reason. Ask before searching in the code.
3. Counter too **low**: rooms may be sold twice. Stop the sale of these nights by setting the rooms with `PUT /staff/room-types/{id}/nights` to what is taken now.
4. Counter too **high**: rooms stay empty; less urgent.
5. Repair one night under its lock, never all of them with one statement:

```sql
BEGIN;
SELECT * FROM room_nights WHERE room_type_id = 17 AND night = '2027-05-14' FOR UPDATE;
UPDATE room_nights n SET
  held = COALESCE((SELECT sum(rooms) FROM reservations r WHERE r.room_type_id = n.room_type_id AND n.night >= r.check_in AND n.night < r.check_out AND r.status IN ('HELD','PAYING')), 0),
  sold = COALESCE((SELECT sum(rooms) FROM reservations r WHERE r.room_type_id = n.room_type_id AND n.night >= r.check_in AND n.night < r.check_out AND r.status IN ('CONFIRMED','CHECKED_IN')), 0)
WHERE room_type_id = 17 AND night = '2027-05-14';
COMMIT;
```

If the `CHECK` refuses this repair, the night really is above its limit: talk to the hotel. Use the statement for future nights only; on past nights, guests who have left still count.

## Payments get no answer

*Alert PaymentsWaiting.*

1. Is it the provider? `rate(hotel_payments_total{outcome="unknown"}[5m])` and their status page.
2. Do **not** set these reservations to `EXPIRED` by hand. Some of these guests have paid.
3. When the provider is back, the reconciler works through 50 payments every 3 seconds per node. Nothing has to be started.
4. If the provider will be away for hours, consider payment at the hotel: with the hotels' consent only.

## PostgreSQL is away

*Alert BookingErrors, with 503 `UNAVAILABLE`.*

1. Guests are told to repeat; their keys make that safe. Nothing is lost that was confirmed.
2. Promote the standby. The nodes find the new primary through the service name; no restart is needed.
3. If the standby was behind, or a backup was restored: before opening, ask the provider about all payment keys of the lost minutes.
4. Watch `hikaricp_connections_pending` afterwards. If it stays high, scale the pods **down**: more pods mean more connections, not more work done.

## Redis is away

*Alert CacheAway or OutboxOld.*

1. Booking is not affected. Search is slower, and answers `503 SEARCH_BUSY` when more than six searches per node need the database at once.
2. Events wait in the outbox. They are sent when Redis returns.
3. If Redis comes back empty, the stream is empty as well. To send the last hour again: `UPDATE outbox SET published_at = NULL WHERE created_at > now() - interval '1 hour';` Readers recognise repeated events.

## One night is wanted by everybody

`hotel_hold_seconds` rises for one hotel while the CPU of the database is low: guests stand in line for one row.

1. Look at the line: `SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock';`
2. Is a transaction holding the row for long? `SELECT pid, now() - xact_start, query FROM pg_stat_activity WHERE state <> 'idle' ORDER BY xact_start;` A person with an open `psql` is a frequent reason.
3. If it is real demand: the night will soon be sold out, and refusals are quick. Otherwise put a waiting line in front of this hotel.

## The house is full and a guest is at the desk

The check-in answered `WALKED`. The refund is on its way (`refund_state`). Book the partner hotel and the taxi. If this happens on more than a few evenings a month,
ask `/staff/overbooking-advice` again with the arrivals of the last months, and lower the percentage with `PUT …/nights`.

## Releasing a new version

Old and new pods share the database, so every migration must suit both. Watch `hotel_inventory_drift` for ten minutes after the release. To go back, deploy the old image; migrations are not undone.
