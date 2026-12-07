# 04 Database design

## PostgreSQL (url-service owns; redirect-service reads via role `redirect_ro`)

```sql
CREATE SEQUENCE key_block_seq START 0 INCREMENT 10000;   -- one nextval per 10,000 ids

CREATE TABLE links (
    key           varchar(32)  COLLATE "C" PRIMARY KEY,
    target        text         NOT NULL CHECK (length(target) <= 2048),
    redirect_code smallint     NOT NULL DEFAULT 302 CHECK (redirect_code IN (301, 302)),
    delete_token_hash char(64)    NOT NULL,        -- SHA-256 of the one-time delete token
    idempotency_key   varchar(64),
    created_at    timestamptz  NOT NULL DEFAULT now(),
    expires_at    timestamptz,
    deleted_at    timestamptz
);
CREATE UNIQUE INDEX links_idempotency_uq ON links (idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX links_expires_idx ON links (expires_at) WHERE expires_at IS NOT NULL AND deleted_at IS NULL;
```

* Primary key is the lookup path; no other index is on the hot path.
* Expired rows are purged by a daily job after 30 days; deleted rows after 30 days.
* Sharding: `hash(key) mod N`, N a power of two, so shards can be split.
* The authoritative DDL is `services/url-service/src/main/resources/db/migration` (Flyway). `timestamptz` everywhere; `COLLATE "C"` keeps keys case-sensitive regardless of database locale.

## Redis
| Key | Value | TTL |
|---|---|---|
| `link:{key}` | `{"t":"…","c":302,"e":epochSecOrNull}` | 1 h ± 10 % jitter, capped at `expires_at` |
| `neg:{key}` | `1` | 60 s |
| `tomb:{key}` | `1` | 10 min when url-service writes it on delete; 1 h when redirect-service writes it for a deleted or expired link |

## click-analytics (own PostgreSQL database `clicks`)
```sql
CREATE TABLE clicks_daily (
    key    varchar(32) COLLATE "C" NOT NULL,
    day    date   NOT NULL,                 -- UTC day
    clicks bigint NOT NULL CHECK (clicks >= 0),
    PRIMARY KEY (key, day)
);
```
Batches of events are folded in memory to (key, day) counts and added with `INSERT … ON CONFLICT (key, day) DO UPDATE SET clicks = clicks_daily.clicks + EXCLUDED.clicks`
in one transaction. Raw events exist only on Kafka (topic `url-shortener.clicks`, 6 partitions keyed by link key). Event:
`{"key":"…","ts":epochMs,"client":"browser|bot|other"}`; no IP address or other personal data. ClickHouse: [ADR 0007](adr/0007-click-aggregates-in-postgresql.md).

## Cache key contract (url-service writes, redirect-service reads)
`link:{key}` = `code|expiresEpochMs|target` (`0` = no expiry) · `neg:{key}` = unknown key · `tomb:{key}` = deleted or expired.
url-service clears `neg:` on create and writes `tomb:` (10 min) and drops `link:` on delete; redirect-service uses a 1 h
jittered TTL for `link:` as a backstop, 60 s for `neg:` and 1 h for `tomb:`. A tombstone always wins over a cached link.
