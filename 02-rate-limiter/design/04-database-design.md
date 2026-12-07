# 04 Data design

## Redis
Key: `rl:{<key>}:<ruleId>`. The braces are a hash tag: every key of one caller lands on one shard so related rules can be
combined later.

| Algorithm | Type | Fields | TTL |
|---|---|---|---|
| token bucket | hash | `t` tokens (decimal), `ts` last update (ms, Redis clock) | time to refill to full + 1 s |
| sliding-window counter | hash | `w` window index, `c` current count, `p` previous count | 2 × window |

Scripts (`src/main/resources/lua/`) take `KEYS[1]` and `ARGV` = limit, period ms, burst, cost, optional `now` ms. The optional
`now` exists for tests only; the service never sends it, so production time is always Redis `TIME` (ADR 0002).

## Rules (planned: PostgreSQL)
```sql
CREATE TABLE rules (
  id text PRIMARY KEY, algorithm text NOT NULL CHECK (algorithm IN ('TOKEN_BUCKET','SLIDING_WINDOW')),
  rate_limit bigint NOT NULL CHECK (rate_limit > 0), period_ms bigint NOT NULL CHECK (period_ms > 0),
  burst bigint NOT NULL CHECK (burst >= 1), failure_policy text NOT NULL DEFAULT 'OPEN'
);
```
