# Pastebin and key-value store

A Dynamo-style distributed key-value store (consistent hashing, replication, tunable quorums, vector clocks, hinted handoff, read
repair) and a pastebin built on it. Java 25 and Spring Boot 4.2; no external database: the store is the database.

| Read | |
|---|---|
| [Status](STATUS.md) | What is done, in progress and next |
| [Specification](design/SPEC.md) | Requirements, capacity, the consistency/availability choices, failure modes |
| [Plans](design/DESIGN-PLAN.md) · [Implementation plan](design/IMPLEMENTATION-PLAN.md) | Work items with status |
| [Prerequisites](PREREQUISITES.md) | Tools, versions, ports |
| [System design documents](design/README.md) | High-level design, data design, API catalogue, ADRs |

## Layout

```
03-pastebin-key-value-store/
├─ design/            whole-system design
├─ services/
│  ├─ kv-node/        one node of the store: ring, replicas, coordinator, HTTP API (any node coordinates any request)
│  └─ paste-service/  the pastebin API; talks to the store with failover across nodes
├─ deploy/compose     4-node cluster + paste service (project "pastebin")
├─ deploy/k8s         StatefulSet for the nodes, Deployment for the paste service; dev/prod overlays
└─ tests/e2e/smoke.sh the journey, including stopping a node and watching it catch up
```

## Run it

```
cd deploy/compose && docker compose up -d --build
bash ../../tests/e2e/smoke.sh
curl -s -X POST localhost:19280/api/v1/pastes -H 'Content-Type: application/json' -d '{"content":"hello","language":"text"}'
```

Host ports 19200–19299: nodes 19201–19204, paste service 19280.
