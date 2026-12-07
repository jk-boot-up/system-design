# 03 Deployment
**Local (Docker Compose, project `rate-limiter`).** Redis 8 :19479 and `ratelimit-service` :19180. `tests/performance/LoadTest.java` drives it.
**Kubernetes** (`deploy/k8s/base`: Deployment, Service, HPA, PDB, NetworkPolicy; `overlays/dev|prod`).
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--deployment.dark.svg">
  <img alt="Deployment diagram" src="diagrams/deployment--deployment.light.svg">
</picture>
| Concern | Setting |
|---|---|
| Latency | place pods in the same zone as the gateways; the decision budget is the 50 ms Redis timeout (ADR 0004), typical decisions are a few ms |
| Scaling | stateless, HPA on CPU; `FALLBACK_INSTANCES` tells the fallback limiter how many pods share a limit (limit ÷ instances) |
| Redis | cluster hash tags (`{key}`) keep one key on one shard; no cross-key operation, so shards scale linearly (SPEC N6) |
| Readiness | Redis excluded: a store outage degrades decisions, it does not remove pods |
| Isolation | NetworkPolicy to Redis and DNS only; non-root, read-only file system |
| Failure policy | per rule: `OPEN` (default; local limits) or `CLOSED` (503) |
