# 10 Event and message catalogue
| Name | Medium | Producer → consumer | Shape | Guarantee |
|---|---|---|---|---|
| `url-shortener.clicks` | Kafka topic, 6 partitions, keyed by link key | redirect-service → click-analytics | `{key, ts, client}` JSON, client = browser, bot or other | at most once at the producer (`acks=1`, queue dropped when full: counted by `redirect.clicks`); at least once at the consumer (offset committed after the batch is stored): counts may rarely double, never block a redirect |
| `link:{key}` | Redis string | url-service (delete) / redirect-service (fill) | JSON `{target, code, expiresAt}` | cache; TTL 1 h + jitter |
| `neg:{key}` / `tomb:{key}` | Redis string | redirect-service / url-service | marker | 60 s / 1 h |
| `key_blocks` | PostgreSQL sequence | url-service instances | ids in blocks of 10 000 | gaps allowed, never reused |
Ordering: per key by partition; no cross-key order is needed (counts are commutative). Schema evolution: add optional fields only; consumers ignore unknown ones.
