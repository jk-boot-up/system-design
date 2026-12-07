# 03 Deployment
**Local (Docker Compose, project `url-shortener`).** PostgreSQL 19, Redis 8, Kafka 4.1 (single KRaft node), `url-service` :19080, `redirect-service` :19081, `click-analytics` :19082; PostgreSQL :19432, Redis :19379, Kafka :19092. `tests/e2e/smoke.sh` runs against it.
**Kubernetes (Kustomize: `deploy/k8s/base` per service, `overlays/dev|prod`).**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--deployment.dark.svg">
  <img alt="Deployment diagram" src="diagrams/deployment--deployment.light.svg">
</picture>
| Concern | Setting |
|---|---|
| Scaling | redirect-service scales on CPU (stateless; L1 cache per pod); url-service small; click-analytics ≤ number of partitions (6) |
| Availability | PodDisruptionBudgets, topology spread over zones, `maxUnavailable: 0` rolling updates, `preStop` sleep and graceful shutdown |
| Probes | startup, readiness, liveness on Actuator; Redis health excluded from readiness (a cache outage must not remove pods) |
| Isolation | NetworkPolicy: ingress only from the edge namespace, egress only to the data namespace and DNS; non-root, read-only root file system, all capabilities dropped |
| Secrets | referenced (`*-secrets`), created by the platform, never committed |
| Images | multi-stage build, class-data-sharing archive for fast start, Trivy scan in CI |
