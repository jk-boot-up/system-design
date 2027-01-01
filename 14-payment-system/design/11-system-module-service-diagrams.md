# 11 System, module and service diagrams

## The system among its neighbours

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--the-system-among-its-neighbours.dark.svg">
  <img alt="The system among its neighbours diagram" src="diagrams/system-module-service-diagrams--the-system-among-its-neighbours.light.svg">
</picture>

## The service and what runs inside it

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--the-service-and-what-runs-inside-it.dark.svg">
  <img alt="The service and what runs inside it diagram" src="diagrams/system-module-service-diagrams--the-service-and-what-runs-inside-it.light.svg">
</picture>

## Who does what when there are several nodes

| Work | Runs on | Kept apart by |
|---|---|---|
| Requests, webhooks | All nodes | Row lock of the payment, unique key |
| Recovery | All nodes, different rows | `FOR UPDATE SKIP LOCKED` and a lease |
| Outbox relay | One at a time, any node | `pg_try_advisory_xact_lock` |
| Reconciliation | All nodes try at 02:30 | `pg_advisory_xact_lock`; the later ones find nothing new |
| Checkpoints | All nodes | Not needed: the newer horizon wins |

No node is special, so there is no leader to elect and none to lose.

## Folders

```
services/payment-service      the system: API, state machine, ledger, recovery, reconciliation, outbox
services/provider-simulator   the card provider, with test cards for every kind of trouble
services/demo-shop            a merchant's shop: page and server
deploy/compose, deploy/k8s    this computer, and a cluster
tests/e2e, tests/performance  the smoke test and story, the browser check, the load test
```
