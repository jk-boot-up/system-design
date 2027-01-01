# 03 Deployment

## On this computer

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--on-this-computer.dark.svg">
  <img alt="On this computer diagram" src="diagrams/deployment--on-this-computer.light.svg">
</picture>

`./run.sh up` builds three images and starts six containers. 600 + 192 + 288 + 288 + 288 + 256 = 1,912 MB is the sum of the limits. A replay is a seventh, short-lived
container from the aggregator image with 288 MB more. All ports are bound to the loopback address.

Two settings are different from production, only so that a demo is not boring: the watermark delay is 10 seconds instead of 30, and an ad counts as hot at 1,000
clicks per second and partition.

## In a cluster

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--in-a-cluster.dark.svg">
  <img alt="In a cluster diagram" src="diagrams/deployment--in-a-cluster.light.svg">
</picture>

The manifests are in `deploy/k8s`; the overlays are for the namespaces `ad-click-aggregation-dev` and `ad-click-aggregation-prod`. Kafka and PostgreSQL are expected
in `ad-click-aggregation-data`; they are run by an operator or a cloud service and are not part of the manifests. The base points the report API to the primary; to use the replica, give it
another `DB_URL`.

| Choice | Why |
|---|---|
| The collector is a StatefulSet | its spill file holds clicks that exist nowhere else; a Deployment would give the next pod an empty disk |
| The aggregator has no autoscaler | with 64 partitions, a change from 8 to 9 workers moves about 7 of them, and each new owner reads 16 minutes of the log again. Size it for the peak |
| `maxSurge: 0` for the aggregator | an extra pod during a rollout would take partitions and give them back a minute later |
| The replay is a job with 6 GB | it remembers every click id of two hours; it does not belong inside a worker with 2 GB |
| Pods run as user 10001, read-only root, no capabilities | the only writable places are `/tmp` and the spill volume |
| `DEV_IMPRESSIONS` is missing from the manifests | with it anyone could sign clicks |

**Rollout of new rules.** Rules are in the aggregator image. During a rollout two versions are active at the same time, each on its own partitions. To make a new rule apply from
an exact minute, deploy it, then replay from that minute on.

The manifests were rendered with `kubectl kustomize`; they were not applied to a cluster here (see `STATUS.md`).
