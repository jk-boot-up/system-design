# Observability and goals

## Goals

| What | Goal | Measured by |
|---|---|---|
| Hold answered under 300 ms | 99 % over 30 days | `hotel_hold_seconds` |
| Search answered under 200 ms | 99 % over 30 days | `hotel_search_seconds` |
| Bookings without a server error | 99.95 % | `http_server_requests_seconds_count{status=~"5.."}` on `/reservations` |
| Counters agree with reservations | Always | `hotel_inventory_drift` = 0 |
| Payments settled | 99.9 % within 1 minute while the provider works | `hotel_payments_waiting` |

`SOLD_OUT` is not an error. A good day for a hotel has many of them, and an alert on 409 would ring on the best evenings of the year.

## Metrics

All are at `/actuator/prometheus`.

| Metric | Labels | What it tells |
|---|---|---|
| `hotel_hold_seconds` | `result`: held, repeated, sold_out, busy … | Speed and outcome together |
| `hotel_search_seconds` | | Speed of search |
| `hotel_search_nights_total` | `source`: cache, database | The hit rate |
| `hotel_payments_total` | `outcome`: approved, declined, voided, unknown | The health of the provider, seen from here |
| `hotel_payments_waiting` | | Guests who paid, perhaps, and are waiting |
| `hotel_version_conflicts_total` | | Lost tries of the optimistic strategy; 0 with the default |
| `hotel_holds_expired_total` | | Guests who gave up. If it rises, look at the payment page |
| `hotel_inventory_drift` | | Nights whose counters are wrong |
| `hotel_outbox_age_seconds` | | How far events are behind |
| `hikaricp_connections_pending` | | Requests waiting for a connection: the earliest sign of overload |

## Alerts

| Alert | Condition | Urgency | Runbook |
|---|---|---|---|
| InventoryDrift | `hotel_inventory_drift > 0` for 2 minutes | Wake somebody: rooms may be sold twice or not at all | [Drift](15-runbooks.md#the-counters-are-wrong) |
| PaymentsWaiting | `hotel_payments_waiting > 20` for 5 minutes | Wake somebody | [Provider](15-runbooks.md#payments-get-no-answer) |
| BookingErrors | More than 1 % server errors over 5 minutes | Wake somebody | [Database](15-runbooks.md#postgresql-is-away) |
| CacheAway | Hit rate under 20 % for 10 minutes | Next working hour | [Redis](15-runbooks.md#redis-is-away) |
| OutboxOld | `hotel_outbox_age_seconds > 300` | Next working hour | [Redis](15-runbooks.md#redis-is-away) |

## The audit

Metrics say how fast the system is; the audit says whether it is right. Once a minute each node compares every future counter with the sum of the reservations. It is one SQL statement, so it sees one moment, and
running bookings cannot confuse it. The same statement runs after every integration test and at the end of the smoke test. It costs a pass over all open reservations; with millions of them it would run on the
standby, hotel by hotel.

## Logs

One JSON object per line. A refused request is not logged as an error. A failed job logs one line and runs again. The line `inventory drift on N nights` has the level `ERROR`, and it should be the rarest line of all.

## Looking into one booking

The reservation tells its own story: `status`, `attempt`, `payment_key`, `refund_state` and `updated_at`. With the payment key, the provider can be asked for the other half.
