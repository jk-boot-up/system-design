# 0. The URL shortener: architecture and the three request paths

Length: about 8 minutes (about 1,000 words). Checked against: [HLD](../01-high-level-design.md), [11 diagrams](../11-system-module-service-diagrams.md), `deploy/compose/compose.yaml`, `tests/e2e/smoke.sh`.
Acronyms spelled out: URL (Uniform Resource Locator), HTTP (Hypertext Transfer Protocol), API (Application Programming Interface), SQL, TTL (time to live).

## Scene 1: Opening (20 s)
**On screen:** title card "The URL shortener"; below it `https://example.com/a/very/long/path?with=query` becoming `https://sho.rt/01LY7VL`.
**Narration:** This video is presented by Jayasekhar Konduru. A U R L shortener turns a long web address into a short one, and sends every visitor who opens the short one to the long one. It sounds small. It is a very good way to learn caching, key design and failure handling. [pause] In this video we look at the whole system, and the three paths a request can take through it.

## Scene 2: The problem in one number (45 s)
**On screen:** two boxes, "WRITES: create a link" with a thin arrow, "READS: open a link" with a thick arrow labelled "100 : 1".
**Narration:** Links are created rarely and opened constantly. We assume one hundred opens for every link created. So the design makes opening a link fast and always available, even if creating links is broken. [pause] That one decision explains why there are three services and not one.

## Scene 3: The three services (80 s)
**On screen:** the system diagram from document 11, services highlighted one at a time with their compose ports: url-service 19080, redirect-service 19081, click-analytics 19082; PostgreSQL 19432, Redis 19379, Kafka 19092.
**Narration:** The first service is url-service. It is the write path. It checks a web address, makes a short key, and stores the link in PostgreSQL. [pause] The second is redirect-service. It is the read path. It looks up a key and answers with a redirect. It uses Redis as a cache, and it can read PostgreSQL, but only through a read only role, so it cannot change a link. [pause] The third is click-analytics. It reads click events from Kafka and keeps a count per link per day. [pause] None of these services calls another over H T T P. They meet only in the database, the cache and the Kafka topic. So if url-service is down, links still open.

## Scene 4: Path one, creating a link (70 s)
**On screen:** left box THE REQUEST: `POST /api/v1/links` with body `{"target":"https://example.com/a/very/long/path?with=query"}` and header `Idempotency-Key`. Right box THE RESULT: `201` with `"key":"…"` and a `deleteToken`, shown once.
**Narration:** Here is the request. A client posts the long address, with an idempotency key, so a retry cannot create a second link. [pause] Now the result. The service answers two zero one, with the short key and a delete token. The token is shown once, and only its hash is stored. [pause] Before it answers, the row is committed in PostgreSQL. A link that was returned is never lost.

## Scene 5: Path two, opening a link (100 s)
**On screen:** the redirect pipeline: Visitor → in-process cache (5 s) → Redis `link:{key}` → PostgreSQL → `302 Location`. Each level lights up on a miss.
**Narration:** Now the hot path. A visitor opens a short link. redirect-service first looks in its own memory, which keeps an entry for five seconds. If it is not there, it asks Redis. If Redis has nothing, it reads PostgreSQL, and then fills Redis for about one hour. [pause] The answer is a three zero two, with the long address in the Location header. [pause] Two other answers matter. A key that never existed gets four zero four. A link that was deleted or has expired gets four ten, Gone. Both are remembered in Redis too, so a scan of random keys does not reach the database.

## Scene 6: Path three, counting clicks (70 s)
**On screen:** the redirect response leaves first; then a small bounded queue appears behind it, feeding Kafka topic `url-shortener.clicks`, then click-analytics, then the table `clicks_daily(key, day, clicks)`.
**Narration:** Counting clicks must never slow a redirect. So the click is recorded after the answer has been sent. It goes into a bounded queue in memory. A background thread sends it to Kafka. If the queue is full, or Kafka is down, the click is dropped and counted. [pause] click-analytics reads batches from Kafka, adds them up per link and day, and writes the totals to its own PostgreSQL database. Counts can lag by a few minutes, and may miss a few clicks. Redirects never wait.

## Scene 7: One journey, end to end (80 s)
**On screen:** the terminal output of `tests/e2e/smoke.sh`, one line per step: `created …`, `redirect ok`, `clicks counted: 4`, `gone after delete`, `SMOKE OK`.
**Narration:** The repository has one test that does everything against the running stack. It creates a link and checks the redirect goes to the right place. It opens the link three more times and waits until four clicks are counted. It deletes the link with the token, and checks the next open answers four ten. It also checks that an unknown key answers four zero four. [pause] The test passes on the compose stack. It is the proof that the three paths work together.

## Scene 8: What is honest, what is open (40 s)
**On screen:** two lists. DONE: services, tests, compose, Kubernetes manifests. NOT YET: 20,000 redirects a second measured, creation load test, deny-list, sharding.
**Narration:** Some things are not done, and we should say so. The target of twenty thousand redirects a second was not measured. A laptop reached about six and a half thousand, with the services mostly idle. Creation was not load tested. A deny-list for bad hosts is planned, not built. And sharding is a design, not code.

## Scene 9: Closing (20 s)
**On screen:** the three paths as one diagram; credit line.
**Narration:** One service writes, one reads, one counts, and the read path stands on its own. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
