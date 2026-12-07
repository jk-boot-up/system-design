# 1. Requirements and capacity: twenty thousand redirects a second

Length: about 7 minutes (about 850 words). Checked against: [SPEC](../SPEC.md) sections 2 and 3, [14 capacity](../14-capacity-and-performance.md).
Acronyms spelled out: URL, HTTP, p99 (ninety-ninth percentile), SLO (service level objective), KB, GB, TB.

## Scene 1: Opening (15 s)
**On screen:** title "Requirements and capacity".
**Narration:** This video is presented by Jayasekhar Konduru. Before we draw any boxes, we write down what the system must do, and how big it must be. The numbers decide the design.

## Scene 2: What it must do (90 s)
**On screen:** table of F1 to F7 with short labels: create for http or https; custom alias, three to thirty-two characters; optional expiry gives 410; redirect 302 by default, 301 on request; delete with a token; click counts; unknown key gives 404.
**Narration:** There are seven functional requirements. Create a short link for a valid H T T P or H T T P S address. Allow a custom alias of three to thirty two characters. Allow an expiry time, after which the link answers four ten. [pause] Redirect visitors. The default is a three zero two, because a three zero one can be cached by browsers and then the clicks are never seen. A link can ask for three zero one if it does not care. [pause] Let the owner delete with a token. Count clicks. And answer four zero four for a key that does not exist.

## Scene 3: How well (90 s)
**On screen:** N1 to N6: redirect p99 under 50 ms, 99.99 % available; create p99 under 200 ms, 99.9 %; keys not guessable and never collide; durable before 201; abuse resistance; click counts may lag.
**Narration:** Now the quality targets. A redirect must answer in under fifty milliseconds at the ninety ninth percentile, and be available ninety nine point nine nine percent of the time. Creation may be slower and a little less available. [pause] Keys must not be guessable in sequence and must never collide. A created link must be stored durably before the answer is sent. [pause] And click counts are allowed to be late, and to lose a few events, because a redirect must never wait for them.

## Scene 4: Turning users into rates (110 s)
**On screen:** a calculation built line by line. INPUT: 100 million new links a month; read to write 100 to 1. RESULT: writes about 40 a second on average, 200 at peak; redirects about 4,000 a second on average, 20,000 at peak.
**Narration:** Assume one hundred million new links a month. A month has about two point six million seconds. So that is about forty creations a second on average, and about two hundred at peak, five times the average. [pause] With one hundred reads for each write, redirects are about four thousand a second on average and twenty thousand at peak. [pause] Twenty thousand is the number the design has to carry.

## Scene 5: Storage and key space (110 s)
**On screen:** INPUT: 5 years × 100 M × 12 = 6 billion links; 500 bytes a row. RESULT: about 3 TB. Key space: 62 to the power 7 = 3,521,614,606,208.
**Narration:** Keep links for five years and that is about six billion links. Each row is about five hundred bytes, with the key, the target address and the metadata. That is about three terabytes. One PostgreSQL primary can hold that, but not forever, so sharding stays in the plan. [pause] How long must a key be? With sixty two characters, digits and upper and lower case letters, seven characters give sixty two to the seventh power. That is three and a half trillion keys. Six billion links use less than two tenths of one percent of that.

## Scene 6: The cache is small (60 s)
**On screen:** a bar showing 20 % of daily links serving 80 % of reads; "about 10 GB of Redis".
**Narration:** Reads follow a skew. About twenty percent of the links serve eighty percent of the opens. So a cache of about ten gigabytes in Redis catches most reads, and the database sees only the misses. [pause] Click events add about four thousand events a second, a hundred bytes each, which is about thirty five gigabytes a day of raw events.

## Scene 7: What was measured (80 s)
**On screen:** table from document 14. Concurrency 4: 1,429 per second, p99 6.7 ms. Concurrency 32: 6,652 per second, p99 16.8 ms. Banner: "20,000 per second: NOT measured".
**Narration:** We also measured the real code. On a laptop, with every container on one machine, four concurrent callers got about fourteen hundred redirects a second, with a ninety ninth percentile of six point seven milliseconds. Thirty two callers got about sixty six hundred a second, at sixteen point eight milliseconds. Both are inside the fifty millisecond budget. [pause] But be careful. The twenty thousand a second target was not reached or measured. The load generator and Docker on Windows were the limit, while the services were mostly idle. These numbers guard against regressions. They are not a capacity claim.

## Scene 8: Closing (15 s)
**Narration:** Requirements say what to build, and the numbers say how big. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
