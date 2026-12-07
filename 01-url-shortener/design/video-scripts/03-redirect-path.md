# 3. The redirect path: three cache levels, 301 against 302, 404 and 410

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0003](../adr/0003-read-write-split.md), [SPEC](../SPEC.md) section 6, code `redirect/resolve/LinkResolver.java`, `RedisLinkCache.java`, `application.yml` (`l1-ttl` 5 s, `link-ttl` 1 h, `negative-ttl` 60 s, `gone-ttl` 1 h), url-service `RedisCacheInvalidator` (tombstone 10 min), `tests/e2e/smoke.sh`.
Acronyms spelled out: HTTP, URL, TTL (time to live), L1, L2 (level one, level two), SQL.

## Scene 1: Opening (15 s)
**On screen:** title "The redirect path".
**Narration:** This video is presented by Jayasekhar Konduru. This is the path that carries almost all the traffic, so it is the path to make fast. Let us follow one request.

## Scene 2: The request and the answer (60 s)
**On screen:** left box THE REQUEST: `GET /g8F2mtn` to port 19081. Right box THE RESULT: `302 Found`, `Location: https://example.com/a/very/long/path?with=query`.
**Narration:** Here is the request. A visitor opens the short link. [pause] Here is the result. The service answers three zero two, and the Location header carries the long address. The browser follows it. The service never fetches the target itself.

## Scene 3: Level one, memory (70 s)
**On screen:** Caffeine cache in the process; "5 seconds"; "one load per key at a time".
**Narration:** The first place to look is the memory of the service itself. Entries stay for five seconds. If a link goes viral, ten thousand requests for one key are answered from memory, and Redis never sees them. [pause] If the key is missing, only one request goes on to load it. The others wait for that one answer. This stops a stampede on a cold key.

## Scene 4: Level two, Redis (90 s)
**On screen:** one Redis round trip reading three keys: `tomb:{key}`, `link:{key}`, `neg:{key}`; table of TTLs: link one hour plus or minus ten percent, neg 60 s, tomb written by the redirect service one hour.
**Narration:** The second place is Redis. One round trip reads three entries: a tombstone, the link, and a negative entry. [pause] A link entry lives about one hour. The time has ten percent of random jitter, so a thousand links cached together do not all expire together. It never outlives the link's own expiry. [pause] A negative entry says this key does not exist. It lives sixty seconds. A tombstone says this link was deleted or has expired.

## Scene 5: Level three, PostgreSQL (80 s)
**On screen:** SQL `SELECT … FROM links WHERE key = ?` using role `redirect_ro`; result decision tree: no row → NotFound; `deleted_at` set or expired → Gone; else Found.
**Narration:** If Redis has nothing, the service reads PostgreSQL by primary key, through a read only role. No row means not found. A row that is deleted, or past its expiry, means gone. Otherwise the link is found. [pause] Whatever the answer, it is written back to Redis, with the time to live that fits it. If Redis itself is down, the read and the write both fail quietly, and the request still succeeds from the database. A cache failure is never a request failure.

## Scene 6: Four answers (80 s)
**On screen:** four rows: FOUND → 302 or 301; NOT FOUND → 404, negative entry 60 s; DELETED or EXPIRED → 410, tombstone; unknown key `unknownkey1` → 404.
**Narration:** There are four answers. Found: a three zero two, or a three zero one if the owner chose it. [pause] Not found: four zero four, and a negative entry, so a scan of random keys is stopped by the cache. [pause] Deleted or expired: four ten, Gone. Never the target of some other link. [pause] The end to end test checks that a made up key, unknown key one, answers four zero four.

## Scene 7: Deleting, and the five second window (90 s)
**On screen:** timeline. t = 0: `DELETE /api/v1/links/{key}` with the token → 204. url-service sets `deleted_at`, deletes `link:{key}`, writes `tomb:{key}` for 10 minutes. t < 5 s: some nodes may still answer 302 from memory. After 5 s: 410.
**Narration:** A delete must reach the cache. url-service sets the deleted time in PostgreSQL, deletes the cached link, and writes a tombstone for ten minutes. The tombstone matters. Without it, a lagging replica could put the deleted link back into Redis. [pause] But the memory level has no way to hear about it. So a deleted link may still redirect for up to five seconds. The design accepts that, and says so. The test waits for the four ten, and passes within that bound.

## Scene 8: Why 302, not 301 (50 s)
**On screen:** two browsers. 301: browser remembers, next visit never reaches us, clicks lost. 302: every visit reaches us.
**Narration:** A three zero one tells the browser to remember the answer. The next visit never reaches our service, so it is never counted, and a later delete cannot take effect for that browser. A three zero two asks the browser to come back every time. That is the safe default.

## Scene 9: Closing (20 s)
**Narration:** Memory, then Redis, then the database. Each level protects the next. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
