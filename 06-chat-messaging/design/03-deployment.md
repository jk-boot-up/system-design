# 03 Deployment
**Local (Docker Compose, project `chat`).** PostgreSQL :19632, Redis :19679, two chat nodes :19681 and :19682 (Alice and Bob on different nodes in `tests/e2e/ChatSmoke.java`).
**Kubernetes** (Deployment, Service, HPA, PDB, NetworkPolicy; overlays).
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--deployment.dark.svg">
  <img alt="Deployment diagram" src="diagrams/deployment--deployment.light.svg">
</picture>
| Concern | Setting |
|---|---|
| Statelessness | any node serves any user; a node only knows its own connections (no stickiness, no session store) |
| Load balancer | WebSocket upgrade, idle timeout > 60 s (clients ping every 15 s), connection draining on rollout |
| Capacity | ~50 000 connections per node (SPEC §3); HPA on CPU **and** connection count (custom metric, open); `ulimit -n` and ephemeral port range raised |
| Rollouts | `terminationGracePeriodSeconds` + `preStop` sleep; clients reconnect and sync, so a node restart is a blip, not data loss |
| Redis | health excluded from readiness: with Redis down, sends still succeed (stored, acked), live delivery pauses |
| Secrets | `CHAT_TOKEN_SECRET` (no default, 32+ chars), DB credentials from the platform |
| Scaling limits | one PostgreSQL primary until `messages` is partitioned by conversation; Redis pub/sub shards by user hash beyond ~1 M ops/s |
