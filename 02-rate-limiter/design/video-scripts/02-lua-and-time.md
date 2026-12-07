# 2. Atomic Lua scripts and one clock

Length: about 6 minutes (about 780 words). Checked against: [ADR 0002](../adr/0002-redis-lua-and-time.md), `lua/token_bucket.lua`, `algo/RedisRateLimiter.java`, [14 capacity](../14-capacity-and-performance.md).
Acronyms spelled out: Redis, Lua, TIME command, WATCH command, ms.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Two callers ask at the same instant, for the last token. Only one may get it. This is the hardest part of a rate limiter, and the answer is small.

## Scene 2: The race (100 s)
**On screen:** INPUT: bucket holds 1 token. Two timelines. Caller A: read 1 → Caller B: read 1 → A writes 0, allowed → B writes 0, allowed. RESULT: two requests allowed, one token.
**Narration:** Here is the input. The bucket has one token left. Two gateways ask together. [pause] Gateway A reads the bucket and sees one token. Gateway B reads and also sees one. A writes zero and is allowed. B writes zero and is allowed. [pause] Here is the result. Two requests passed, with one token. With two hundred callers, the limit would mean nothing.

## Scene 3: Why not retry (50 s)
**On screen:** WATCH, MULTI, EXEC: conflict → try again; each retry is another round trip.
**Narration:** Redis can watch a key, and refuse a write if the key changed. Then the caller must try again. Under heavy load, many callers retry many times, and each retry is a round trip. That is slow exactly when speed matters.

## Scene 4: The script (90 s)
**On screen:** the Lua file: HMGET state → compute → HSET → PEXPIRE, one box labelled "atomic, one round trip".
**Narration:** The answer is a Lua script that runs inside Redis. Redis runs one script at a time. While it runs, nothing else touches the data. The script reads the bucket, works out the new tokens, decides, writes the state, and sets an expiry. All in one round trip. [pause] The expiry is clever. The state is needed only until the bucket would be full again. After that, a new key starts full anyway. So idle keys cost nothing.

## Scene 5: One clock (100 s)
**On screen:** two gateway clocks: 12:00:00.000 and 12:00:00.900. Script line `redis.call('TIME')`. Note: "tests may pass `now`; the service never does".
**Narration:** Now, time. If each gateway sent its own clock, a gateway whose clock runs fast would add tokens too early. A slow one would add them too late. [pause] So the script asks Redis for the time, with the TIME command. Every decision for a key uses one clock. Skew between gateways cannot create or destroy tokens. [pause] The script accepts a time argument, but only for tests, so that the Java and Lua versions can be compared on fixed times. The service never sets it.

## Scene 6: Key hygiene (40 s)
**On screen:** key rules: 1 to 256 printable characters; braces `{` `}` refused.
**Narration:** One more rule. Keys may not contain curly braces. In Redis cluster, braces choose which shard holds a key. A caller who could put braces in a key could pick its own shard. So they are refused.

## Scene 7: Closing (15 s)
**Narration:** One script, one round trip, one clock. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
