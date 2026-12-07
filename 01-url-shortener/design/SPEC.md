# URL shortener: system design specification

| | |
|---|---|
| Status | Draft 1 |
| Scope | Create short links, redirect, expire, delete, count clicks |
| Stack | Java 25, Spring Boot 4.2, PostgreSQL 19, Redis 8, Kafka 4.1; Kubernetes |

## 1. Problem statement

Turn a long URL into a short one (`https://sho.rt/aZ3k9Qx`) and redirect visitors to the long URL. Reads (redirects) outnumber writes
(creations) by about 100 to 1, so the design optimises the read path: it must stay fast and available even if the write path or the
primary database is down.

## 2. Requirements

### 2.1 Functional

| ID | Requirement |
|---|---|
| F1 | Create a short link for a valid `http` or `https` URL. The same request twice may return two different links. |
| F2 | Optional custom alias (3–32 characters, `[A-Za-z0-9_-]`), rejected if taken. |
| F3 | Optional expiry time. An expired link answers `410 Gone`. |
| F4 | Visiting a short link answers a redirect to the target (`302` by default so clicks are counted; `301` per link on request). |
| F5 | Anyone can look up a link; deleting needs the delete token returned once at creation. A deleted link answers `410 Gone`, never another link's target. |
| F6 | Click counts per link (total and per day). |
| F7 | Unknown key answers `404`. |

### 2.2 Non-functional

| ID | Requirement |
|---|---|
| N1 | Redirect latency p99 under 50 ms server side; availability 99.99 %. |
| N2 | Creation latency p99 under 200 ms; availability 99.9 %. |
| N3 | Short keys are not guessable in sequence and never collide. |
| N4 | A link, once created, is never lost (durable before the 201 is returned). |
| N5 | Abuse resistance: rate limit creation, reject private-network and own-domain targets, deny-list for known bad hosts. |
| N6 | Click counting may lag by minutes and may lose a bounded few events under failure; redirects never wait for it. |

### 2.3 Out of scope (first version)

Accounts and billing, QR codes, link previews, custom domains, A/B routing.

## 3. Capacity estimates

| Quantity | Value | Derivation |
|---|---|---|
| New links | 100 M / month | assumption |
| Write rate | ~40 / s average, 200 / s peak | 100 M / 2.6 M s, ×5 peak |
| Read:write | 100:1 | assumption |
| Redirect rate | ~4,000 / s average, 20,000 / s peak | |
| Retention | 5 years, ≈ 6 B links | 100 M × 60 |
| Row size | ≈ 500 B | key, target (up to 2 KB, average 150), metadata, indexes |
| Storage | ≈ 3 TB links | 6 B × 500 B |
| Key space | 7 Base62 chars = 62⁷ ≈ 3.5 T keys | covers 6 B links 580 times over |
| Cache | 20 % of daily links serve 80 % of reads; ~10 GB Redis | |
| Click events | ~4,000 / s, ~100 B each, ≈ 35 GB / day raw | |

## 4. Architecture

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--architecture.dark.svg">
  <img alt="Architecture diagram" src="diagrams/spec--architecture.light.svg">
</picture>

* **url-service** (write path): validates and normalises the URL, allocates a key, stores the link, answers lookups and deletes.
* **redirect-service** (read path): resolves key → target from Redis, falls back to a PostgreSQL read replica, fills the cache.
  Emits a click event after answering, fire-and-forget.
* **click-analytics**: consumes the `clicks` topic, folds batches into per-link daily counts in PostgreSQL, serves counts.

Services share no code and no database tables across the write/read split except the `links` table, which `redirect-service` reads
through a read-only role (ADR 0003).

## 5. Key generation

Decision in [ADR 0002](adr/0002-key-allocation.md): range allocation plus a bijective scrambler.

1. A PostgreSQL sequence hands each url-service instance a **block** of 10,000 ids per lease.
2. An instance hands out ids from its block in memory (no database call per link). A crashed instance loses the unused rest of its
   block; this only leaves gaps.
3. The id is passed through a fixed bijective **scrambler** (multiply by an odd constant modulo 62⁷, then add a constant) so
   consecutive ids give unrelated keys, then encoded in Base62, padded to 7 characters.
4. Custom aliases live in the same unique key column and are checked by the unique constraint.

Because the scrambler is a bijection on [0, 62⁷), two different ids can never produce the same key, so there is no collision
handling and no retry loop. Custom aliases share the key column; a 7-character alias must contain `-` or `_`, which generated keys never do, so the two spaces are disjoint ([ADR 0006](adr/0006-api-conventions.md)).

## 6. Key flows

**Create.** Client → url-service: validate, normalise (scheme and host lowercase, strip fragment), check deny-list, next id from
block, scramble, Base62, `INSERT` into `links`. On a unique violation (only possible for aliases) answer `409`.
Return `201` with the short URL. Durable commit happens before the response.

**Redirect.** Edge → redirect-service: `GET /{key}`. Redis `GET link:{key}`. Hit → `302` with `Location`. Miss → read replica →
fill Redis (TTL 1 h with ±10 % jitter, capped at the link's expiry) → `302`. Not found → store a short negative entry (60 s) so a scan of random keys does not hit the
database → `404`. Deleted or expired → `410`.

**Delete.** url-service marks the row `deleted_at`, deletes the Redis entry, and writes a tombstone entry (`410`) with a short TTL so
replica lag cannot resurrect it.

**Click.** After the response is written, the redirect-service publishes `{key, ts, client}` (client is browser, bot or other; no country, no IP address) to Kafka. If Kafka is
unavailable the event is dropped and counted in a metric (N6).

## 7. Data design

Summary; full DDL in [04](04-database-design.md).

* `links(key PK, target, redirect_code, delete_token_hash, idempotency_key, created_at, expires_at, deleted_at)`.
* `key_blocks` sequence for range leases.
* Redis `link:{key}` → JSON; `neg:{key}`; `tomb:{key}`.
* `clicks_daily(key, day, clicks)` in click-analytics's own PostgreSQL database, folded from Kafka batches ([ADR 0007](adr/0007-click-aggregates-in-postgresql.md)). ClickHouse is the scale-out path.
* Sharding when one PostgreSQL primary is too small: hash(key) over N shards; the key is the shard key, so every operation touches
  one shard (see ADR 0004).

## 8. Cross-cutting concerns

| Concern | Approach |
|---|---|
| Rate limiting | Token bucket per client in Redis at the edge for creation; separate generous limit for redirects per IP. |
| Abuse | URL validation, private-address and loop refusal, deny-list, report endpoint (later). |
| Caching | Cache-aside, negative and tombstone entries, jittered TTL, request coalescing per key in-process to stop stampedes. |
| Observability | RED metrics per endpoint, cache hit ratio, click-event drop counter, trace ids. SLOs: redirect availability 99.99 %, latency p99 50 ms. |
| Security | TLS, no open redirect to private ranges, delete token (stored hashed) on delete, RFC 9457 errors, Idempotency-Key on create, parameterised SQL only. |

## 9. Failure modes

| Failure | Effect | Mitigation |
|---|---|---|
| Redis down | Reads hit the replica | Replica sized for 10 % of reads; circuit breaker, then serve from replica with in-process LRU |
| Replica down | Cache misses fail | Fall back to primary at reduced rate; cache hit path unaffected |
| Primary down | No creations | Redirects continue; creations answer `503` with `Retry-After` |
| Kafka down | Clicks lost | Drop and count; alert on drop rate |
| url-service instance crash | Gap in ids | Accepted |
| Hot key (viral link) | One Redis shard hot | In-process cache with 5 s TTL on redirect-service instances |

## 10. Extensions

Custom domains, QR codes, per-link analytics dashboards, multi-region active-active with region-prefixed key ranges.

## 11. Technology choices

PostgreSQL (strong uniqueness, simple, scales to sharding by key; also holds click aggregates at this size), Redis (low-latency cache), Kafka (durable click stream).
A key-value store such as Cassandra was considered for links; see [ADR 0001](adr/0001-links-store.md). ClickHouse: [ADR 0007](adr/0007-click-aggregates-in-postgresql.md).
