# Notification system: specification
| | |
|---|---|
| Status | Draft 1 |
| Scope | Multi-channel notifications with preferences, retries and failover |
| Stack | Java 25, Spring Boot 4.2, PostgreSQL 19 |

## 1. Problem
Services across a company need to tell users things (order shipped, password reset) by email, SMS or push, without each one
re-implementing templates, opt-outs, retries and provider quirks, and without ever sending the same message twice because a caller
retried, nor losing one because a worker died.

## 2. Requirements
| ID | Requirement |
|---|---|
| F1 | `POST` a notification for a user and a template; it fans out to the template's channels. |
| F2 | **Idempotent:** the same `Idempotency-Key` returns the same notification; the same key with a different body is 422. |
| F3 | Preferences per user: address per channel, channel on/off, opt-out per template, quiet hours with time zone. |
| F4 | `CRITICAL` priority (password reset) bypasses opt-out, quiet hours and the rate limit; `NORMAL` does not. |
| F5 | Every suppressed delivery records *why* (`CHANNEL_DISABLED`, `NO_ADDRESS`, `OPTED_OUT`, `RATE_LIMITED`). |
| F6 | Delivery is at least once with retries (exponential backoff, full jitter), a bounded attempt budget, then `DEAD`; an operator can re-queue. |
| F7 | Several providers per channel fail over; a permanent failure (bad address) is not retried or failed over. |
| N1 | Accepting a notification and queueing its deliveries is atomic. |
| N2 | Any number of dispatcher instances run concurrently without double sends; a crashed worker's work is taken over after a lease. |
| N3 | Templates escape HTML in email; a missing parameter rejects the request instead of sending a blank. |
| N4 | Design target: 10 M notifications/day (116/s average, 1,000/s peak). |

## 3. Capacity
10 M notifications/day × ~2.2 channels = 22 M deliveries/day; peak 2,500 deliveries/s. A delivery row is ~1 KB: 22 GB/day; keep 30 days hot (660 GB) then archive or partition by month. Queue claim is an indexed range scan on `(next_attempt_at)` over only `PENDING/SENDING` rows (partial index), so its cost does not grow with history. One PostgreSQL primary comfortably handles thousands of claims/s; beyond that, partition the queue by `hash(user_id)` or move the queue to Kafka (ADR 0001). Provider latency (100–500 ms) dominates: 2,500/s × 0.3 s ≈ 750 concurrent sends, cheap with virtual threads.

## 4. Architecture
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--architecture.dark.svg">
  <img alt="Architecture diagram" src="diagrams/spec--architecture.light.svg">
</picture>
**Outbox.** The `deliveries` table is the queue. The API inserts the notification and its deliveries in one transaction, so there is no window where a notification is accepted but its deliveries are lost (the classic dual-write problem with a separate broker).
**Claim.** `UPDATE … WHERE id IN (SELECT … FOR UPDATE SKIP LOCKED LIMIT n) RETURNING *` moves rows to `SENDING` with a lease; concurrent dispatchers skip each other's rows. `CRITICAL` first, then oldest due.
**Lease.** A `SENDING` row whose lease expired is claimable again: a dead worker's deliveries are re-sent (hence *at least once*; providers receive the delivery id to de-duplicate).
**Retry.** `delay = uniform(0, min(cap, base·2^(attempt-1)))`; after `max-attempts` → `DEAD`.
**Quiet hours.** Evaluated at accept time in the user's zone (DST-safe); `next_attempt_at` is set to the window's end.
**Rate limit.** Counted from `deliveries` in the last hour per user and channel (`NORMAL` only).

## 5. Failure modes
| Failure | Behaviour |
|---|---|
| Provider down | retry with backoff, then next provider, then `DEAD` after 6 attempts |
| Dispatcher crash mid-send | lease expires (60 s), another instance re-sends; possible duplicate at the provider (needs provider-side idempotency) |
| API retry by the caller | same key → same notification, 200 |
| Database down | API 5xx, nothing accepted silently; dispatchers idle |
| Bad template parameters | 400 `MISSING_PARAM`, transaction rolled back, nothing stored |
| Poison provider bug | caught, treated as retryable, bounded by the attempt budget |

## 6. Security and privacy
Addresses live only in `preferences`/`deliveries` (rendered bodies may contain personal data: retention is a deployment decision, see 04). The API has no authentication in this repository: it is internal, behind the platform's mTLS and a network policy (open item: caller authentication and per-caller quotas).
