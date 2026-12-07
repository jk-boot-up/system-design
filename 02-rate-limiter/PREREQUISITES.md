# Prerequisites

| Tool | Version | Used for |
|---|---|---|
| JDK | 25 (LTS) | service |
| Spring Boot | 4.2 | service |
| Gradle | 9.9 (wrapper) | build |
| Docker | recent | Redis 8 for tests and the local stack |

Host ports 19100–19199: 19180 ratelimit-service, 19379+100 → 19479 Redis.
