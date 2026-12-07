# 03 Deployment
**Local (Docker Compose, project `typeahead`).** PostgreSQL :20332, two suggest nodes :20381/:20382, nginx edge :20380 (`deploy/compose/nginx.conf`: `proxy_cache`, `proxy_cache_lock`, stale-while-revalidate). `tests/e2e/smoke.sh` checks suggestions through the edge, caching, 304, learning and blocking.
**Kubernetes** (Deployment, Service, HPA, PDB, NetworkPolicy; overlays).
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--deployment.dark.svg">
  <img alt="Deployment diagram" src="diagrams/deployment--deployment.light.svg">
</picture>
| Concern | Setting |
|---|---|
| Readiness | a node is ready only after its first trie build (so a new pod never serves empty suggestions) |
| Scaling | read-only and stateless: HPA on CPU; the edge absorbs most traffic (a popular prefix is one request per 30 s per edge) |
| Jobs | `jobs-enabled` can turn off flush/rebuild on API-only pods (not needed normally) |
| Memory | trie size ∝ distinct queries (100 M queries ≈ tens of GB: shard by first letter or language, or prune with the minimum score) |
| Database | tiny load: one batched statement per second per node plus a rebuild scan every 30 s when changed |
| Isolation | NetworkPolicy to PostgreSQL and DNS |
