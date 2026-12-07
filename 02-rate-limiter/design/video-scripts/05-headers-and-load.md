# 5. Headers, observability and load

Length: about 5 minutes (about 650 words). Checked against: [09 API](../09-api-catalogue.md) (response headers), [13 observability](../13-observability-and-slos.md), [14 capacity](../14-capacity-and-performance.md).
Acronyms spelled out: IETF, HTTP, API, SLO, p99.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. A limit is only fair if the caller can see it. Here is how the service tells callers where they stand, and how we watch the service itself.

## Scene 2: What the caller sees (110 s)
**On screen:** THE RESPONSE headers on 200: `RateLimit-Policy: "api";q=100;w=1`, `RateLimit: "api";r=199;t=1`, `RateLimit-Limit: 100`, `RateLimit-Remaining: 199`, `RateLimit-Reset: 1`, `Cache-Control: no-store`. On 429 also `Retry-After: 1`.
**Narration:** Every answer carries headers, allowed or denied. Two families are sent. One follows the I E T F drafts for structured rate limit headers: the policy, with the quota and the window, and the current state with the remaining units and the seconds to reset. The other is three plain headers, limit, remaining and reset, which most clients read today. [pause] A denied answer adds a retry after header, in seconds, rounded up, never less than one. [pause] And decisions are never cached, so the cache control header says no store.

## Scene 3: Reading the numbers right (50 s)
**On screen:** `degraded: true` badge; "429 takes nothing from the caller".
**Narration:** Two details. A denied request takes nothing from the caller, so waiting is enough. And the body has a degraded flag. If it is true, the answer came from the local fallback, and the limit is per instance, not global.

## Scene 4: What the service tells us (60 s)
**On screen:** dashboard sketch: decisions by rule and outcome; breaker gauge; request latency.
**Narration:** The service publishes metrics for Prometheus. Decisions by rule and outcome show who is being limited, and how often. The breaker gauge shows when Redis is out. Together with request latency, these answer the questions an operator asks first.

## Scene 5: The load test (90 s)
**On screen:** table: 4 callers 1,496 per second p99 4.65 ms (within 5 ms); 16 callers 3,865 p99 8.46 ms; 64 callers 3,489 p99 48.6 ms. CPU: service 3.6 %, Redis 0.4 %.
**Narration:** The load test is a small Java program that sends decisions to the running stack. At four callers the ninety ninth percentile is four point six five milliseconds, inside the budget. At sixteen and sixty four it is over. [pause] But the servers were nearly idle. The ceiling, about thirty eight hundred requests a second, is the load generator and Docker on Windows. So this is a guard for regressions. It does not show capacity. The target of two hundred thousand decisions a second needs a Linux load generator on separate hardware. That run does not exist yet, and the capacity numbers in the specification remain estimates.

## Scene 6: Closing (15 s)
**Narration:** Tell the caller, watch the service, and be honest about what was measured. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
