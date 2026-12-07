# 0004 Shard by hash of key
**Status:** accepted for the future. **Decision:** when needed, shard `links` by `hash(key) mod 2^n`. Every operation is by key, so no cross-shard queries on the hot path; owner listings fan out. **Consequence:** there is no owner listing today.
