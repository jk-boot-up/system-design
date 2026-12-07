# 0. The rate limiter: where it sits and what a decision costs

Length: about 7 minutes (about 900 words). Checked against: [HLD](../01-high-level-design.md), [11 diagrams](../11-system-module-service-diagrams.md), [09 API](../09-api-catalogue.md), `application.yml`.
Acronyms spelled out: API, HTTP, IETF (Internet Engineering Task Force), Redis (not an acronym), Lua (not an acronym), JSON.

## Scene 1: Opening (20 s)
**On screen:** title "The rate limiter"; a gate with a counter.
**Narration:** This video is presented by Jayasekhar Konduru. A rate limiter answers one question, very quickly: may this caller do this thing now? If yes, the request goes on. If not, the caller is told to wait. Let us see how the system answers, and what it costs.

## Scene 2: Why limits exist (50 s)
**On screen:** three cases: a login form being guessed, one client using all the capacity, an expensive report being requested in a loop.
**Narration:** Limits protect three things. Passwords, from guessing. Fairness, so one greedy client cannot use the capacity of all the others. And expensive work, like a report, from being requested in a loop. [pause] A limit must be exact enough to trust, cheap enough to ask on every request, and it must never be the reason the product is down.

## Scene 3: The pieces (70 s)
**On screen:** system diagram: Gateway → ratelimit-service :19180 → Redis :19479; rules box; local fallback box.
**Narration:** There is one service, ratelimit-service, and one store, Redis. A gateway, or any caller, sends a decision request. The service finds the rule, runs one small script in Redis, and answers. [pause] The rules come from configuration, and are checked when the service starts. A bad rule stops the start. A half applied rule set never runs. [pause] If Redis cannot answer in time, a local copy of the algorithms in memory takes over.

## Scene 4: One decision (110 s)
**On screen:** left box THE REQUEST: `POST /api/v1/decisions` `{"rule":"api","key":"203.0.113.9","cost":1}`. Right box THE RESULT, allowed: status `200`, `{"allowed":true,"limit":100,"remaining":199,"retryAfterMs":0,"resetAfterMs":5,"degraded":false}`. Below, denied: status `429`, `code: RATE_LIMITED`, `Retry-After: 1`.
**Narration:** Here is the request. The rule is api, the key is a client address, and the cost is one unit. [pause] Here is the result when allowed. The status is two hundred. The body says the limit is one hundred a second, and one hundred ninety nine units remain. [pause] When denied, the status is four twenty nine, and nothing is taken from the caller. The status itself carries the decision, so a gateway needs no parsing to act on it. And a header says how many seconds to wait.

## Scene 5: The three rules shipped (60 s)
**On screen:** table. `api`: token bucket, 100 per second, burst 200, fail open. `expensive`: token bucket, 10 per second, burst 20, fail open. `login`: sliding window, 5 per minute, fail closed.
**Narration:** Three rules ship with the service. The api rule allows one hundred requests a second, with bursts up to two hundred. The expensive rule allows ten a second, with bursts of twenty. And the login rule allows five attempts a minute. If the store is down, the first two let traffic through. The login rule does not. We come back to why.

## Scene 6: What it costs (80 s)
**On screen:** table from document 14. Concurrency 4: 1,496 per second, p99 4.65 ms. 16: 3,865, p99 8.46 ms. 64: 3,489, p99 48.6 ms. Note: "service CPU 3.6 %, Redis 0.4 %".
**Narration:** The goal is a decision in under five milliseconds at the ninety ninth percentile. On a laptop, with four callers, we measured four point six five milliseconds. With sixteen and sixty four callers the latency grew. But look at the machines. The service used under four percent of a processor, and Redis under one percent. The queueing is in the load generator and in Docker on Windows. So these numbers guard the code against regressions. They are not a capacity claim. The target of two hundred thousand decisions a second has not been measured.

## Scene 7: Closing (20 s)
**Narration:** One hop, one script, one answer, and a plan for when the store is gone. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
