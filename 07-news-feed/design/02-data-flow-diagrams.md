# 02 Data flow diagrams
**Publish a post**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams.light.svg">
</picture>
**Read the home feed**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams-2.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams-2.light.svg">
</picture>
| Data | Where | Lifetime |
|---|---|---|
| users (counters), follows, posts (`deleted` flag) | PostgreSQL | permanent |
| `feed:{user}` ZSET (≤ 800 ids), `feed:built:{user}` marker | Redis | 30 days, rebuilt from PostgreSQL when absent |
Celebrity = `follower_count ≥ 10 000` at post time; the decision reads the counter maintained in the follow/unfollow transaction.
