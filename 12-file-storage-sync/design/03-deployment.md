# 03 Deployment
**Local (Docker Compose, project `filesync`).** PostgreSQL :20232, SeaweedFS S3 :20233, sync nodes :20281/:20282. `tests/e2e/SyncSmoke.java` is a reference client: it chunks, uploads only the missing chunks, edits, conflicts and syncs between two "devices" over two nodes.
**Kubernetes** (Deployment, Service, HPA, PDB, NetworkPolicy; overlays; no Redis).
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--deployment.dark.svg">
  <img alt="Deployment diagram" src="diagrams/deployment--deployment.light.svg">
</picture>
| Concern | Setting |
|---|---|
| Statelessness | any node serves any request; commits are one transaction; GC is guarded by an advisory lock so it can run on every node safely |
| Long polling | holds a request thread (virtual threads make this cheap); ingress idle timeout above the 25 s wait |
| Storage | object storage with versioning off (chunks are immutable); lifecycle rules not needed because GC owns deletion |
| Scale | metadata (PostgreSQL) is the limit: shard by user id (all of one user's rows together), chunk bytes scale in object storage |
| Isolation | NetworkPolicy to PostgreSQL, S3, DNS |
