# 1. Token bucket against sliding window

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0001](../adr/0001-algorithms.md), `lua/token_bucket.lua`, `lua/sliding_window.lua`, `algo/InMemoryRateLimiter.java`, `application.yml`. All worked numbers below are computed from the script formulas.
Acronyms spelled out: Redis, Lua, ms (millisecond).

## Scene 1: Opening (15 s)
**On screen:** title "Two algorithms".
**Narration:** This video is presented by Jayasekhar Konduru. There are many ways to count requests. This service uses two. Each one is right for a different job. Let us see how they work, with real numbers.

## Scene 2: Four that were rejected (60 s)
**On screen:** FIXED WINDOW: two bursts at the boundary, double the limit. SLIDING LOG: one entry per request, memory grows with traffic. LEAKY BUCKET: requests wait in a queue, delays. Each crossed out.
**Narration:** A fixed window counts per minute. But a client can send a full limit at the end of one minute, and a full limit at the start of the next, twice the limit in a moment. A sliding log keeps every request, so memory grows with traffic. A leaky bucket queues requests, which adds delay. We want none of these.

## Scene 3: Token bucket, the idea (70 s)
**On screen:** a bucket holding up to 200 tokens; a tap adding 100 per second; each request takes one.
**Narration:** A token bucket is a bucket that fills at a steady rate. The api rule adds one hundred tokens each second, and the bucket holds at most two hundred. Each request takes tokens. If there are enough, the request goes through. If not, it is denied. [pause] That gives two behaviours. A long term rate of one hundred a second. And a burst of up to two hundred after a quiet time. The state is only two numbers, so memory is tiny.

## Scene 4: Token bucket, exact numbers (120 s)
**On screen:** INPUT: limit 100, period 1000 ms, burst 200, cost 1. Box SCALED UNITS: capacity = burst × period = 200,000; one millisecond adds `limit` = 100 units; one request costs cost × period = 1,000 units. RESULT: an empty bucket needs `ceil(1000 / 100)` = 10 ms for the next token.
**Narration:** Floating point numbers can disagree between two implementations. So the script uses whole numbers only. Here is the input: a limit of one hundred, a period of one thousand milliseconds, a burst of two hundred, and a cost of one. [pause] Tokens are stored multiplied by the period. So the bucket holds two hundred thousand units when full. One millisecond adds one hundred units. One request costs one thousand units. [pause] Here is the result. If the bucket is empty, the next request needs one thousand units. At one hundred units a millisecond, that is ten milliseconds. The service tells the caller to retry in ten milliseconds. [pause] A new key starts with a full bucket. And if the clock moves backwards, no tokens are destroyed.

## Scene 5: Sliding window counter (120 s)
**On screen:** INPUT: login rule, limit 5, window 60 s; previous window had 4 requests; now 15 s into the new window; current count 0. Formula: `estimate = previous × (1 − into/window) + current`. RESULT: 4 × 0.75 + 0 = 3.0; request 1 → estimate 4; request 2 → estimate 5; request 3 → 6 > 5, denied; wait `window − into` = 45 s.
**Narration:** The sliding window counter fixes the boundary problem with two counters, not a list. It keeps the count of the current window and of the previous one. [pause] Here is the input. The login rule allows five a minute. The last window saw four attempts. We are fifteen seconds into the new window, a quarter of it. [pause] The estimate counts the previous window by how much of it still overlaps. Three quarters of four is three. So the estimate is three. [pause] Here is the result. One more attempt makes four, another makes five, and the next would make six, so it is denied. The caller must wait forty five seconds, the rest of this window. The answer is an estimate, not exact. That is the price of two counters.

## Scene 6: Which one when (70 s)
**On screen:** two columns. TOKEN BUCKET: APIs, controlled bursts, exact. SLIDING WINDOW: logins, quotas, smooth, no boundary burst, small error.
**Narration:** Use the token bucket for normal API traffic, where a short burst is fine and the average matters. Use the sliding window for rules like login attempts, where a burst at a boundary would be a problem. The first is exact. The second is smooth but approximate.

## Scene 7: One test for both (60 s)
**On screen:** "15 scenarios" running against `InMemoryRateLimiter` and the Redis scripts; "200 parallel callers".
**Narration:** Both algorithms exist twice. Once in memory, in Java, and once as scripts in Redis. One suite of fifteen scenarios runs against both, and both must give the same answers. It includes two hundred callers at the same time. That is how we know the fallback behaves like the real thing.

## Scene 8: Closing (15 s)
**Narration:** Two counters or two numbers, whole number arithmetic, one set of tests. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
