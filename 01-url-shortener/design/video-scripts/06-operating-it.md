# 6. Security, observability and runbooks

Length: about 8 minutes (about 1,000 words). Checked against: [12 security](../12-security-design.md), [13 observability and SLOs](../13-observability-and-slos.md), [15 runbooks](../15-runbooks.md), [ADR 0006](../adr/0006-api-conventions.md), code `RedisLinkCache`, `AsyncClickSink`, `RedisCacheInvalidator`.
Acronyms spelled out: SSRF (server-side request forgery), DNS (Domain Name System), TLS (Transport Layer Security), SHA (Secure Hash Algorithm), RFC (Request for Comments), SLO (service level objective), SLI (service level indicator), p99, RED (rate, errors, duration).

## Scene 1: Opening (15 s)
**On screen:** title "Operating it".
**Narration:** This video is presented by Jayasekhar Konduru. A system is not finished when it works. It is finished when you can defend it, watch it, and fix it at three in the morning.

## Scene 2: Threats and controls (110 s)
**On screen:** table from document 12, three rows at a time. THREAT: guessing keys → scrambled ids, negative cache. THREAT: redirect to internal targets → only http and https, private and loopback addresses refused. THREAT: unauthorised delete → token returned once, stored as a SHA-256 hash, constant time compare. THREAT: resurrecting a deleted link → tombstones, only url-service invalidates, read only database role.
**Narration:** Start with the threats. Guessing keys: the ids are scrambled, and a negative cache stops random scans reaching the database. [pause] Redirecting to internal targets, a kind of S S R F: only H T T P and H T T P S are accepted, and loopback, private and own domain addresses are refused when the link is created. [pause] Unauthorised delete: the delete token is two hundred fifty six random bits, shown once. Only its S H A two fifty six hash is stored, and it is compared in constant time. [pause] Resurrecting a deleted link: tombstones in the cache, and a redirect service that has a read only role, so it cannot undo a delete.

## Scene 3: What is not covered (70 s)
**On screen:** a red list. NOT BUILT: host deny-list, report endpoint. OPEN: D N S rebinding, a host that resolves to a public address when checked and a private one later; re-check at redirect time.
**Narration:** And what is not covered. A deny list of known bad hosts is planned, but not built. So a link to a phishing site is accepted today. [pause] A host can also be checked at creation, and later point to an internal address. That is called D N S rebinding. Checking again at redirect time is an open item. [pause] Saying this plainly is part of a security design.

## Scene 4: Errors and retries (50 s)
**On screen:** THE REQUEST: second `POST` with the same `Idempotency-Key` and the same target → same link. Same key, different target → rejected. Error body shape: `application/problem+json` with a stable `code`.
**Narration:** Two small API rules help clients. A retry with the same idempotency key returns the same link, and the same key with a different target is refused. Errors use the R F C nine four five seven problem format, with one shape and a stable code for every error.

## Scene 5: What we promise (80 s)
**On screen:** SLO table. Redirect correct answers 99.99 % per month; redirect p99 under 50 ms; create 99.9 % and 200 ms; clicks stored over clicks redirected at least 99 %; oldest unconsumed click under five minutes.
**Narration:** Now what we promise. Redirects answer correctly ninety nine point nine nine percent of the time each month. A correct answer includes a four zero four or a four ten. Only a five hundred counts as a failure. [pause] The ninety ninth percentile stays under fifty milliseconds. Creation is ninety nine point nine percent and two hundred milliseconds. [pause] For clicks, at least ninety nine percent of redirected clicks must be stored, and the oldest waiting click must be under five minutes old.

## Scene 6: What we can see (90 s)
**On screen:** metric names on a dashboard sketch: `http_server_requests_seconds`; `redirect.resolve{source=redis|db|db_miss|redis_error}`; `redirect.clicks{outcome=sent|dropped_queue_full|dropped_error|dropped_send_failed}`; `clicks.stored`, `clicks.skipped`. Formula: cache hit ratio = 1 − (db + db_miss) ÷ requests.
**Narration:** The services publish metrics for Prometheus. The standard request metrics give rate, errors and duration for every route. [pause] A counter called redirect resolve says where each answer came from: Redis, the database, a database miss, or a Redis error. The in memory level is not counted, so the cache hit ratio is one minus the database answers over all requests. [pause] A counter called redirect clicks says whether each click was sent, or dropped, and why. Logs carry the trace identifier. The key is logged, but the target address is not, at the normal level.

## Scene 7: Alerts (60 s)
**On screen:** alert table. PAGE: error budget burn, fast 14.4 × for 5 min, slow 6 × for 30 min; PAGE: p99 over 50 ms for 10 min. TICKET: cache hit ratio under 90 % for 15 min; click drop over 1 % for 10 min; click lag over 5 min.
**Narration:** Alerts follow the promises. Burning the error budget fast, or slowly, pages a person. So does a slow ninety ninth percentile. [pause] A falling cache hit ratio, a high click drop rate, or a click lag opens a ticket, because none of them hurts a visitor yet.

## Scene 8: Runbooks (110 s)
**On screen:** four runbook cards. REDIRECTS SLOW: many `db` answers → cache problem; few → CPU or memory, scale out. REDIS DOWN: misses go to the database, restart, refills in minutes. CREATIONS FAIL WITH 503: primary down, fail over, redirects continue. A BAD LINK MUST GO NOW: set `deleted_at` in SQL, then delete `link:{key}` and set `tomb:{key}` in Redis.
**Narration:** Each alert has a runbook. Redirects slow? Look at where answers come from. Many database answers mean a cache problem. Few, and the pods themselves are busy, so add copies. [pause] Redis down? Every miss goes to the database. Watch its load, restart Redis, and the cache refills in minutes. [pause] Creations failing with five zero three? The primary is down. Fail over. Redirects carry on. [pause] A bad link must go now? Today there is no admin interface. An operator sets the deleted time in S Q L, then deletes the cached link in Redis and sets a tombstone by hand. The runbook says so, and it is on the open list.

## Scene 9: Closing (20 s)
**Narration:** Know the threats, say what is not covered, measure what you promise, and write down what to do when it breaks. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
