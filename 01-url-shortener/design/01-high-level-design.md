# 01 High-level design

## Context
Visitors follow short links; API clients create and manage them. Everything else is internal.

## Containers
See the architecture diagram in [SPEC §4](SPEC.md#4-architecture).

| Container | Responsibility | Scales on |
|---|---|---|
| url-service | Write path, key allocation, link CRUD | create rate (small) |
| redirect-service | Read path, cache | redirect rate (large, stateless) |
| click-analytics | Aggregation | event rate |

## Request paths
* **Hot path (redirect):** edge → redirect-service → Redis → 302. No database, no Kafka wait.
* **Cold path:** miss → replica → fill cache.
* **Write path:** client → url-service → PostgreSQL primary → 201.

## Quality attributes
| Attribute | Design response |
|---|---|
| Availability of reads | Cache plus replica; independent of the write path |
| Latency | One Redis round trip; edge may cache `301` links |
| Durability | Synchronous commit before 201 |
| Scalability | Stateless services; Redis cluster; shard PostgreSQL by key |
| Abuse resistance | Validation, deny-list, rate limits |
