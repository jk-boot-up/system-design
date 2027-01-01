# 13 Observability and objectives

Errors that shout are the smaller problem here. What costs money is quiet: a payment that waits for ever, an event nobody applied, a cent that is missing every day. So the important measures are about **age** and **difference**, not about error rates.

## Objectives

| Objective | Measured as | Target |
|---|---|---|
| A payment can be taken | Share of `POST /v1/payments` without a 5xx | 99.95 percent in 30 days |
| It is quick apart from the provider | Request time minus provider time | p99 below 100 ms |
| Unknown does not stay unknown | Operations resolved within 60 s of their creation | 99 percent |
| Nothing is parked for long | Age of the oldest pending operation | below 26 h, one report cycle |
| Events are fresh | Age of the oldest outbox row | below 5 s, 99.9 percent of minutes |
| The books are right | Audit questions answered with no | always 0 |

## Metrics of the service

On `/actuator/prometheus`:

| Metric | Says |
|---|---|
| `payment_provider_call_seconds` by operation | How slow the provider is |
| `payment_provider_answers_total` by operation and result | `timeout`, `http_503`, `no_free_place`: each has another remedy |
| `payment_provider_places_free` | How close we are to refusing to wait |
| `payment_outcomes_total` by result, source, operation | Who found the truth. A growing share of `recovery` or `reconciliation` means the direct way is getting worse, long before anybody complains |
| `payment_webhooks_total` by outcome | `conflict`, `unmatched`, `bad_signature` should be zero |
| `payment_operations_pending`, `_parked`, `_oldest_seconds` | The queue of open questions |
| `payment_outbox_age_ms`, `payment_outbox_failures_total` | Is Kafka reachable |
| `payment_reconciliation_breaks_open` | Money that needs a person |
| `http_server_requests_seconds` | Rate, errors, time |

## Alerts

| Alert | Condition | Who |
|---|---|---|
| Provider gives no answers | Unknown share above 20 percent for 5 minutes | Wake somebody, [runbook](15-runbooks.md) |
| Old question | Oldest pending above 1 h | Working hours; wake at 26 h |
| Contradiction | Any `conflict` in 10 minutes | Wake somebody: we and the provider disagree about money |
| Books | Audit not ok | Wake somebody, stop payouts |
| Outbox | Age above 60 s for 5 minutes | Working hours |
| No report | No reconciliation run for yesterday by 06:00 | Working hours |
| Open breaks | Above 20, or suspense above 1,000.00 | Finance, daily |

A declined card is not an error and has no alert. A sudden change of the decline rate does: it is often the first sign of card testing or of a broken integration.

## Following one payment

`GET /v1/payments/{id}` lists every operation with its attempts and with who resolved it. The operation id is also the key at the provider, so one value finds the payment in our logs, in the provider's console and in the report.

The structured logs, metrics and health addresses are in the service. Dashboards and an alert manager are not part of the local stack: Prometheus and Grafana together would need several hundred megabytes that the four gigabytes of the Docker machine do not have to spare.
