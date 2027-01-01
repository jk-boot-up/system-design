# 03 Deployment

## On one computer

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--on-one-computer.dark.svg">
  <img alt="On one computer diagram" src="diagrams/deployment--on-one-computer.light.svg">
</picture>

The limits add up to 2,048 MB. Two payment nodes are there because most of the interesting questions (who retries, who relays, what if one dies) have no meaning with one. `./run.sh up` builds and starts everything, `./run.sh down` removes it with its data.

## In a cluster

The manifests are in `deploy/k8s`: a base and two overlays. Both render with `kubectl kustomize`; they were not applied to a cluster here.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--in-a-cluster.dark.svg">
  <img alt="In a cluster diagram" src="diagrams/deployment--in-a-cluster.light.svg">
</picture>

| Choice | Reason |
|---|---|
| Three pods at least, spread over zones, disruption budget of two | A zone can go away during a deployment |
| At most 12 pods | 12 pods × 10 connections = 120 connections. More pods would only queue at the database |
| `maxUnavailable: 0`, 10 s pause before stopping, 20 s for open requests | A request cut off is not lost, but it costs the shopper a wait for recovery |
| Read-only root, no capabilities, no service account token | Nothing in the pod needs them |
| Egress only to the database, Kafka, the name service and public addresses on 443 | A taken-over pod cannot look around inside |
| No special pod for recovery, relay or the nightly job | Locks in PostgreSQL share the work; there is nothing to elect |

The dev overlay runs one pod and adds the provider simulator. In production the simulator does not exist.

## Releasing a change

Schema changes come first and must fit the old code: add a column, deploy, use it, and remove the old one a release later. A new version of the service must be able to finish operations that the old one started, because recovery picks up whatever is pending. For that reason the meaning of an operation row is never changed, only extended.

## A database that is lost

The synchronous standby has every acknowledged commit. The switch takes about half a minute, during which the API answers `503`; no payment is in doubt, because intentions that were committed are on the standby and recovery goes through them. An asynchronous standby would be cheaper and could lose the last moments of intentions. A captured payment without a row here is the worst case of this system: only the report would find it, as `UNKNOWN_HERE`.
