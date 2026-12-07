# 03 Deployment
**Local (Docker Compose, project `tickets`).** PostgreSQL :20132, Redis :20179, booking nodes :20181/:20182; `tests/e2e/smoke.sh` runs two buyers over two nodes (hold conflict, confirm, idempotent confirm, release, waiting room).
**Kubernetes** (Deployment, Service, HPA, PDB, NetworkPolicy; overlays).
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--deployment.dark.svg">
  <img alt="Deployment diagram" src="diagrams/deployment--deployment.light.svg">
</picture>
| Concern | Setting |
|---|---|
| Statelessness | any node serves any buyer; every race is decided by row locks in PostgreSQL |
| Flash sales | scale nodes ahead of an on-sale; the **single PostgreSQL primary** is the limit (seat rows are the contention): keep transactions short, size connection pools to the primary, never exceed it with node count |
| Redis | only waiting-room events depend on it (fail closed for those); other events are unaffected |
| Edge | the waiting room limits what reaches the database; real bot defence and per-IP limits belong at the edge (open) |
| Egress | NetworkPolicy allows the payment provider endpoint only |
