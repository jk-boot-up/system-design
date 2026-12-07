# 01 High-level design
One deployable (`notification-service`): REST API and dispatcher. Running the dispatcher in every pod is the simplest scale-out (SKIP LOCKED makes it safe); set `notify.dispatcher-enabled=false` on API-only pods to separate the two when send load needs different sizing.
Quality: durability by transactional outbox; availability = stateless pods + PostgreSQL HA; no ordering guarantee across notifications (not needed).
