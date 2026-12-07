# 3. At-least-once, retries, backoff with jitter, dead letters

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0003](../adr/0003-at-least-once.md), [ADR 0004](../adr/0004-backoff-and-dead-letter.md), `core/Backoff.java`, `delivery/Dispatcher.java`, `application.yml` (max-attempts 6, backoff-base 2 s, backoff-cap 5 m), [07 states](../07-state-diagrams.md), API `POST /api/v1/deliveries/{id}/retry`.
Acronyms spelled out: API, SES (Simple Email Service), HTTP.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Providers fail. Networks fail. Workers crash. A notification system must keep trying, but not forever, and not all at once. Here is how.

## Scene 2: Why not exactly once (90 s)
**On screen:** timeline: provider accepts message → crash → no `SENT` recorded. From outside: "provider never got it" and "provider got it" look the same.
**Narration:** Can we send each message exactly once? Not across a provider. Suppose the provider accepts the message, and then our worker crashes before it writes the sent state. After the restart, we cannot tell this from a message the provider never saw. [pause] So we choose. Better to send a duplicate, than to lose the message. That is at least once delivery. We pass the delivery identifier to providers that can remove duplicates, as some of the big ones can.

## Scene 3: Two kinds of failure (80 s)
**On screen:** RETRYABLE: timeout, five hundred from provider → back to PENDING. PERMANENT: bad address, rejected → FAILED, no retry. Unexpected exception → treated as retryable, still counted.
**Narration:** A provider can fail in two ways. A retryable failure, like a timeout, may work later. A permanent failure, like a bad address, never will, so retrying is waste. The permanent one goes straight to failed. And if a provider has a bug and throws something unexpected, the delivery is treated as retryable, so it is not lost, but the attempt budget still limits it.

## Scene 4: Backoff with full jitter (130 s)
**On screen:** INPUT: base 2 s, cap 5 min. Formula: `delay = random in [0, min(cap, base × 2^(attempt−1))]`. RESULT, ceilings per attempt: 1 → 2 s; 2 → 4 s; 3 → 8 s; 4 → 16 s; 5 → 32 s; 6 → 64 s. Chart: 1,000 retries spread evenly across the ceiling vs all at the same second.
**Narration:** Here is the input. A base of two seconds, and a cap of five minutes. After attempt n, the delay is a random number between zero and the smaller of the cap and two seconds times two to the power n minus one. [pause] Here is the result. The ceilings are two, four, eight, sixteen, thirty two, and sixty four seconds. The random choice below the ceiling is called full jitter. [pause] Why random? Suppose the provider is down for a minute, and a thousand deliveries fail. If each waited exactly four seconds, all a thousand would come back at once, and knock the provider over again. With jitter, they spread out.

## Scene 5: Six attempts, then dead (90 s)
**On screen:** attempts 1 to 6; after the sixth failure → `DEAD`. `GET /api/v1/deliveries?status=DEAD`; `POST /api/v1/deliveries/{id}/retry` → `202`; on a SENT delivery `409 NOT_RETRYABLE`.
**Narration:** After six attempts, a delivery stops. It becomes dead. It is not deleted. An operator can list dead deliveries, find the cause, and requeue one. The retry call moves it from dead, or failed, back to pending. On any other state it answers four zero nine.

## Scene 6: The crash case, again (60 s)
**On screen:** lease expiry returns the row to the queue; attempts counts it.
**Narration:** A crashed worker is the same story, told by the lease. After sixty seconds the delivery is claimed again, and the attempt counter goes up. A delivery that keeps crashing workers also ends in dead, not in an endless loop.

## Scene 7: Closing (15 s)
**Narration:** Send at least once, retry with jitter, and stop at six. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
