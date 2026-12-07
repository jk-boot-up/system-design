# 4. When Redis fails: fail-open, fail-closed, local fallback

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0004](../adr/0004-failure-policy.md), `decision/ResilientLimiter.java`, `rules/FailurePolicy.java`, `application.yml` (timeout 50 ms, breaker 50 % of 20 calls, minimum 10, open 5 s), [09 API](../09-api-catalogue.md), [15 runbooks](../15-runbooks.md), [14 capacity](../14-capacity-and-performance.md).
Acronyms spelled out: HTTP, ms, OTP not used.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. A rate limiter sits in front of everything. So if the limiter breaks, everything can break. The first rule of its design: the limiter must not be the reason the product is down.

## Scene 2: A slow store is a failed store (60 s)
**On screen:** timeout `50 ms`; a Redis call taking 400 ms marked as failed.
**Narration:** The decision has a budget of a few milliseconds. So the call to Redis has a timeout of fifty milliseconds. A slow store is treated as a failed store. We do not wait.

## Scene 3: The circuit breaker (100 s)
**On screen:** states CLOSED → OPEN → HALF-OPEN. Settings: window 20 calls, opens at 50 % failures, minimum 10 calls, stays open 5 seconds.
**Narration:** A circuit breaker watches the last twenty calls. If half of them fail, after at least ten calls, it opens. While it is open, no call goes to Redis at all. The answer comes at once from the fallback. [pause] After five seconds, the breaker lets a few calls through to test. If they work, it closes again.

## Scene 4: Two policies (130 s)
**On screen:** two columns, same event: "Redis unreachable". FAIL OPEN, rule `api`: answered by the local limiter, limit ÷ instances; response has `degraded: true`. FAIL CLOSED, rule `login`: refused, `503 STORE_UNAVAILABLE`, `Retry-After: 5`.
**Narration:** What does a rule do when the shared store is gone? Each rule chooses. [pause] A fail open rule keeps going. The api rule is one of them. The local limiter answers, enforcing this instance's share, the limit divided by the number of instances. Limits are now per instance, not global. But they are still enforced. The answer is marked degraded. [pause] A fail closed rule refuses. The login rule is one. Five attempts a minute protect passwords. If we let everything through while the store is down, an attacker only has to wait for an outage. So the service answers five zero three, with a retry after header of five seconds. [pause] The default is open. A security rule must ask for closed.

## Scene 5: A bug found by measuring (80 s)
**On screen:** timeline: first request after start → `degraded: true`. Cause: connecting and loading both scripts took more than 50 ms. Fix: warm-up before the pod reports ready.
**Narration:** The measurements found a real bug. The first decision after start up was answered by the local fallback, marked degraded. Connecting to Redis, and loading the two scripts, took longer than the fifty millisecond timeout. [pause] The fix is a warm up. The service connects, and loads both scripts, before the pod says it is ready.

## Scene 6: Health and metrics (70 s)
**On screen:** `health.redis.enabled: false`; counters `ratelimit_decisions_total{rule,outcome}` with outcomes `allowed`, `denied`, `fallback_allowed`, `fallback_denied`, `refused`; gauge `ratelimit_breaker_open`.
**Narration:** A pod does not become unready when Redis is down. That is on purpose. If every pod left rotation, the limiter would be down, which is the very thing we want to avoid. [pause] Instead, the metrics tell the story. Counters show allowed, denied, fallback allowed, fallback denied, and refused decisions for every rule. And a gauge shows whether the breaker is open. [pause] A runbook says what to do. If fallback counts rise, check Redis first.

## Scene 7: Closing (20 s)
**Narration:** Time out fast, break the circuit, then choose per rule: keep going, or refuse. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
