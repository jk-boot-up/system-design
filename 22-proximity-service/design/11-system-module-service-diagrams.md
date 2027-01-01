# System, services, modules

## System context

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-context.dark.svg">
  <img alt="System context diagram" src="diagrams/system-module-service-diagrams--system-context.light.svg">
</picture>

## Services and what each one owns

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--services-and-what-each-one-owns.dark.svg">
  <img alt="Services and what each one owns diagram" src="diagrams/system-module-service-diagrams--services-and-what-each-one-owns.light.svg">
</picture>

| Module | Knows | Does not know |
|---|---|---|
| `geo` | Geometry, sorted keys, trees, locks | Spring, SQL, what a café is |
| `world` | How to invent places from a seed | Where they are stored |
| `places` | HTTP, SQL, Redis, owners | How an index works inside |
| `friends.core` | Who sees whom and when to skip | Redis, WebSocket, the clock |
| `friends` | Connections, channels, settings | Places |

The arrows point one way only: `geo` and `friends.core` could be moved into another program as they are. The bench (`./gradlew bench`) does that: it runs the indexes without Spring.

## Files

```
22-proximity-service/
├─ run.sh                       up, demo, test, load, down
├─ services/places-service/     indexes, search, change feed, cell explorer
├─ services/friends-service/    connections, channels, privacy
├─ deploy/compose/              six containers for this computer
├─ deploy/k8s/                  base and two overlays
├─ tests/e2e/                   smoke test, two phones on two nodes
├─ tests/performance/           load generator and measured results
└─ design/                      these documents, decisions, animation
```
