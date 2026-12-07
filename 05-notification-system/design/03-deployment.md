# 03 Deployment
**Local (Docker Compose, project `notifications`).** PostgreSQL :19532 and `notification-service` :19580 (API and dispatcher in one process). The shipped providers only log (ADR 0005). `tests/e2e/smoke.sh`: three channels delivered, idempotent replay, opt-out, restart.
**Kubernetes** (Deployment, Service, HPA, PDB, NetworkPolicy; overlays).
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--deployment.dark.svg">
  <img alt="Deployment diagram" src="diagrams/deployment--deployment.light.svg">
</picture>
| Concern | Setting |
|---|---|
| Scaling | every pod runs both the API and a dispatcher; `FOR UPDATE SKIP LOCKED` makes any number of dispatchers safe; scale on CPU or on queue depth (`PENDING` rows due) |
| Splitting roles | at high volume run dispatcher-only pods (`notify.dispatcher-enabled=true`) and API-only pods (`false`) so a send storm never starves the API |
| Egress | NetworkPolicy allows only PostgreSQL, DNS and the provider endpoints |
| Secrets | provider credentials via the platform's secret store (when real providers exist) |
| Database | primary with PITR backups; partition `deliveries` by month beyond ~100 M rows; keep 30 days hot (SPEC §3) |
| Callers | internal only: mTLS and a NetworkPolicy; the API has no authentication of its own (open item) |
