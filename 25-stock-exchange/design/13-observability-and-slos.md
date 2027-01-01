# Observability

## 1. The four questions

| Question | Signal |
|---|---|
| Does anybody take orders? | `sum(exchange_primary)` is exactly 1 |
| How long does an order wait? | `exchange_order_seconds`: from the arrival at the door until the outcome is published |
| Would we survive a failure now? | `exchange_standby_in_sync` |
| Is what people see up to date? | events visible minus `exchange_projector_next_event` |

## 2. Service level objectives

| Objective | Measured as | Goal | Budget for 30 days of 8 trading hours |
|---|---|---|---|
| Orders are answered | share of orders with an answer other than `OUTCOME_UNKNOWN` | 99.99% | 1 of 10,000 orders |
| Orders are answered quickly | share below 50 ms from door to outcome | 99% | 1 of 100 orders |
| Somebody takes orders | share of seconds with one primary | 99.99% | 86 seconds |
| The standby is in sync | share of minutes | 99.9% | 14 minutes |
| History is fresh | share of minutes in which it is less than 5 s late | 99.5% | 72 minutes |

One takeover costs about two seconds of the 86. Losing a confirmed order has no budget: it is a failure of the design and not of the month.

## 3. Metrics of the engine

| Metric | Meaning | What to look for |
|---|---|---|
| `exchange_matching_seconds` | Numbering and matching one command | A jump means a pause of the thread |
| `exchange_journal_force_seconds` | One forced write | The disk. It is the floor of the latency |
| `exchange_order_seconds` | Door to outcome | What members feel, without the network |
| `exchange_ring_depth{ring=…}` | How much waits in front of each stage | The stage behind a full ring is the slow one |
| `exchange_replication_lag_commands` | Stored here, not confirmed there | Grows when the line or the other disk is slow |
| `exchange_commands_total`, `…_durable_total`, `…_committed_total` | How far each stage is | The differences between them |
| `exchange_journal_batches_total` | Forced writes | Commands divided by batches is the batch size |
| `exchange_waits_for_standby` | 1 while results need the standby | |
| `exchange_diverged`, `exchange_epoch`, `exchange_recovery_milliseconds` | Health of the pair | |

Quantiles come from a histogram with 32 buckets for each doubling, so they are at most about 3% too high. They cover the time since the start of the process. A
mean is not offered, because a mean hides exactly the orders that people complain about.

Quantiles of two nodes cannot be averaged or added. Look at the primary alone.

## 4. Alerts

They are in `deploy/observability/alerts.yml`, and each one names its [runbook](15-runbooks.md).

| Alert | When | Wakes somebody up? |
|---|---|---|
| `ExchangeHasNoPrimary` | 10 s | yes |
| `ExchangeHasTwoPrimaries` | 5 s | yes. Only one can confirm orders, but the other still holds connections |
| `StandbyNotInSync` | 1 min | yes, during trading hours |
| `StandbyDiverged` | at once | yes: there is a bug |
| `OrdersSlow` | 2 min | no, a ticket |
| `HistoryLate` | 1 min | no, a ticket |

## 5. Logs

The engine logs only what happens rarely: recovery, a change of role, standby lost or in sync, going alone, a cut journal. One JSON object a line. There is no log line for an order: the
journal is that log, and it is complete and ordered. The gateway writes structured logs in the format of the Elastic Common Schema.

To follow one order, take its id. It is the number of its command, so its record is at byte 64 × (id − 1) of the journal, and every event about it names it.

## 6. Measuring latency without fooling oneself

- The load generator plans each order for a moment and counts from the plan. If the exchange stands still for 50 ms, all orders of those 50 ms are late. A generator that waits
  for an answer before it sends the next order would send nothing in the bad moment, and report a fine result.
- Maximum and 99.9th percentile are shown beside the median.
- The time inside the exchange and the time seen from outside are two different numbers; both are reported.

## 7. Trying it

`docker compose -f deploy/compose/compose.yaml --profile metrics up -d prometheus` starts Prometheus on port 21590 with these rules (192 MB more).
