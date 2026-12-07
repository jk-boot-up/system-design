# Prerequisites

| Tool | Version | Used for |
|---|---|---|
| JDK | 25 (LTS) | all services |
| Spring Boot | 4.2 | services |
| Gradle | 9.9 (wrapper) | builds |
| Docker | recent, 4 GB+ memory | PostgreSQL 19, Redis 8, Kafka 4.1, Testcontainers |

Host ports (range 19000–19099, chosen so they never collide with other systems in this repository):

| Port | Component |
|---|---|
| 19080 | url-service |
| 19081 | redirect-service |
| 19432 | PostgreSQL |
| 19379 | Redis |
| 19092 | Kafka |
| 19082 | click-analytics |
