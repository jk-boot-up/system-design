# 03 Deployment
**Local (Docker Compose).** PostgreSQL :20032, S3-compatible store (SeaweedFS) :20033, two video nodes :20081/:20082, nginx edge cache :20080. ffmpeg is in the node image. `tests/e2e/smoke.sh` uploads a generated clip and plays the ladder through the edge.
**Kubernetes** (Deployment, Service, HPA, PDB, NetworkPolicy; overlays).
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--deployment.dark.svg">
  <img alt="Deployment diagram" src="diagrams/deployment--deployment.light.svg">
</picture>
| Concern | Setting |
|---|---|
| Two roles | every node can run workers; at scale run worker-only pods with CPU requests sized for ffmpeg and scale them on queue depth (QUEUED rows), API pods on request rate |
| Resources | ffmpeg is CPU-heavy: workers get their own node pool; `terminationGracePeriodSeconds` long enough to finish or abandon (lease expiry recovers) |
| Storage | object storage with lifecycle rules for abandoned `UPLOADING` sources (open) |
| Edge | in production a CDN replaces the compose nginx; keep the same cache keys and TTLs |
| Isolation | NetworkPolicy to PostgreSQL, object store, DNS |
