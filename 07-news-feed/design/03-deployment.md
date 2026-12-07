# 03 Deployment
**Local (Docker Compose, project `newsfeed`).** PostgreSQL :19732, Redis :19779, two feed nodes :19781 and :19782. `tests/e2e/smoke.sh` posts on one node and reads on the other.
**Kubernetes** (Deployment, Service, HPA, PDB, NetworkPolicy; overlays).
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--deployment.dark.svg">
  <img alt="Deployment diagram" src="diagrams/deployment--deployment.light.svg">
</picture>
| Concern | Setting |
|---|---|
| Node ids | the Snowflake id has a 10-bit node id (≤ 1 024 nodes); on Kubernetes allocate it per pod (e.g. from a StatefulSet ordinal or a lease); today it is configuration — **open item**: two pods sharing an id could mint equal ids |
| Fan-out | runs inside the node that received the post (best effort); a durable fan-out queue (Kafka) is the open item that makes it crash-safe |
| Scaling | read-heavy (≈ 5 000 : 1 CPU split in favour of reads): scale nodes on CPU; Redis memory is the capacity driver (≈ 30 KB per active user) |
| Redis | health excluded from readiness; loss means slower reads (rebuild), not errors |
| Database | read replicas for hydration and rebuilds; shard `posts` by author, `follows` by follower |
| Isolation | NetworkPolicy to PostgreSQL, Redis, DNS; non-root, read-only file system |
