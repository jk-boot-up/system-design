# Deployment

## On one computer

`deploy/compose/compose.yaml` starts five containers. All ports are bound to `127.0.0.1`.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--on-one-computer.dark.svg">
  <img alt="On one computer diagram" src="diagrams/deployment--on-one-computer.light.svg">
</picture>

The limits add up to 1,376 MB. There is no load balancer on purpose: tests choose the node, and so prove that two nodes together keep the rules.

| Setting | Local value | Default | Reason for the difference |
|---|---|---|---|
| `HOTEL_DEV_MODE` | true | false | Token endpoint, invented hotels, race laboratory |
| `HOTEL_PAY_WINDOW` | 5s | 20s | The reconciler can be watched without waiting |
| `HOTEL_TOKEN_SECRET` | a fixed text | none | Without a secret of 32 characters the service refuses to start |
| `HOTEL_STRATEGY` | CONDITIONAL | CONDITIONAL | Also `PESSIMISTIC` or `OPTIMISTIC` |

## In a cluster

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--in-a-cluster.dark.svg">
  <img alt="In a cluster diagram" src="diagrams/deployment--in-a-cluster.light.svg">
</picture>

The manifests are in `deploy/k8s`, with overlays `dev` and `prod`. They render with `kubectl kustomize`; they have not been applied to a cluster here. The databases are
expected in the other namespace and are not part of the manifests.

| Decision | Reason |
|---|---|
| 3 to 12 pods, scaled at 55 % CPU | Search is CPU work: 90 counters read, priced and sorted |
| 10 connections per pod | 12 × 10 = 120 connections. PostgreSQL works best with few active ones |
| `maxUnavailable: 0` | A new version starts before an old pod goes |
| 10 s before the stop, then up to 20 s to finish | The balancer needs a moment; a running payment gets its answer |
| Redis is not part of readiness | Without Redis the service still works. If readiness failed, all pods would leave together |
| Network policy | In from the edge only; out to the data namespace, DNS and port 443 |

## Changing the schema while the service runs

Flyway runs at start, and old and new pods work side by side for minutes. So every change is made in two releases: add the new column and write both; then, a release later, stop
using the old one and drop it. An index on a big table is made with `CREATE INDEX CONCURRENTLY`, in a migration of its own.
