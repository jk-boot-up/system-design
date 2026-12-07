# 03 Deployment
**Local (Docker Compose, project `ride`).** PostgreSQL, Redis, two ride nodes (ports in `deploy/compose/compose.yaml`); `tests/e2e/smoke.sh` runs a full trip across nodes.
**Kubernetes** (Deployment, Service, HPA, PDB, NetworkPolicy; overlays).
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--deployment.dark.svg">
  <img alt="Deployment diagram" src="diagrams/deployment--deployment.light.svg">
</picture>
| Concern | Setting |
|---|---|
| Statelessness | any node serves any request (N4); the sweeper runs on every node and is safe because of `FOR UPDATE SKIP LOCKED` |
| Redis | required for matching: with it down, new rides fail (503-class), accepted trips continue; readiness does not depend on it so pods are not killed |
| Scale | location writes dominate (250 k/s at 1 M drivers): scale nodes on CPU, shard Redis by cell prefix so a query touches few shards |
| Offer delivery | drivers poll (`GET /drivers/me/offer`); a push channel (WebSocket, project 06 style) is the open item at large scale |
| Isolation | NetworkPolicy to PostgreSQL, Redis, DNS only |
