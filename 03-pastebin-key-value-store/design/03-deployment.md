# 03 Deployment
**Local (Docker Compose, project `pastebin`).** A four-node cluster (`kv1`–`kv4`, :19201–19204; N=3 replicas per key, so there is always a spare node to hold hinted writes) and `paste-service` :19280. `tests/e2e/smoke.sh` stops a node and keeps writing.
**Kubernetes.** `kv-node` is a **StatefulSet** (stable network identities `kv-0`, `kv-1`, … so the static membership list stays valid); `paste-service` is a Deployment.
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--deployment.dark.svg">
  <img alt="Deployment diagram" src="diagrams/deployment--deployment.light.svg">
</picture>
| Concern | Setting |
|---|---|
| Membership | static list of node addresses in configuration (ADR 0006); change by rolling restart, one node at a time |
| Quorum safety | PodDisruptionBudget `maxUnavailable: 1` (set in `deploy/k8s/base/kv-node`) so a node drain can never take two replicas of a key at once with N=3, R=W=2 |
| Spread | topology spread constraints place kv pods over zones; two replicas on one host would defeat replication |
| Internal API | `/internal/v1/*` guarded by `KV_INTERNAL_TOKEN` (secret) **and** a NetworkPolicy allowing only kv pods and paste-service |
| Storage | none yet: memory only (ADR 0005); a restart empties a node and repair refills it from the others |
| Readiness | a node is ready when it can answer; paste-service retries other nodes on failure (failover client) |
