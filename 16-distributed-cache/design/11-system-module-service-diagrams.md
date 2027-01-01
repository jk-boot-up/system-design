# 11 System, modules, services

## Services and who may call whom
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--services-and-who-may-call-whom.dark.svg">
  <img alt="Services and who may call whom diagram" src="diagrams/system-module-service-diagrams--services-and-who-may-call-whom.light.svg">
</picture>

## Modules and what they may depend on
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--modules-and-what-they-may-depend-on.dark.svg">
  <img alt="Modules and what they may depend on diagram" src="diagrams/system-module-service-diagrams--modules-and-what-they-may-depend-on.light.svg">
</picture>
- `store` knows nothing of networks. It could be used inside an application as it is.
- `ring`, `cluster` and `resp` are the contract. They live in the library, and the node takes them from there, so there is one definition of "who owns this key".
- `catalog-api` never imports the node, except in tests, where it starts three of them.

## Where to read first
| To understand | Read | Then |
|---|---|---|
| Eviction | `TinyLfuPolicy` | `EvictionBench` |
| Stampedes | `LoadingCache.fetchWithLease` | `Segment.lease`, `endLease` |
| Failover | `Membership` | `MembershipTest` |
| Moves | `Rebalancer.targets` | `NodePartsTest` |

## Builds
Three Gradle builds with their own wrapper. `cache-node` and `catalog-api` include `cache-client` as source (`includeBuild`), so a change of the protocol is compiled and tested on both sides at once. The images are built with `services/` as the context for the same reason.
