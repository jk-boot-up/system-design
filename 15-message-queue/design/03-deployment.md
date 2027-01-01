# 03 Deployment

## On this computer

`deploy/compose/compose.yaml`: one controller, three brokers in three pretended zones, one container with the tools. All memory limits together are 1,504 MB. Every port is bound to
127.0.0.1.

```mermaid
flowchart LR
  subgraph docker[Docker, project message-queue]
    K[controller<br>160 MB] --- V0[(volume)]
    B1[broker-1<br>320 MB] --- V1[(volume)]
    B2[broker-2<br>320 MB] --- V2[(volume)]
    B3[broker-3<br>320 MB] --- V3[(volume)]
    T[tools<br>384 MB] --> B1 & B2 & B3
  end
  H[your program] -->|"20501, 20502, 20503"| docker
  U[your browser] -->|"20510 to 20513"| docker
```

A client must reach *each* broker, because it talks to the leader. An address that works inside the Docker network does not work outside. Every broker therefore announces two addresses, one for its
neighbours and one for the outside, and a client chooses with `QUEUE_INSIDE`. A load balancer in front would not help: it would send the client to a random broker, which refuses.

## In Kubernetes

`deploy/k8s`: a stateful set for the brokers, one for the controller, headless services, a disruption budget and network policies. The overlays render; they were not applied to a cluster here.

| Setting | Value | Why |
|---|---|---|
| Stateful set, own volume for each pod | | broker 2 must come back as broker 2, with its data; copying terabytes again would take hours |
| Headless service | | every pod has its own name; clients need to reach a certain one |
| Pods start in parallel | `podManagementPolicy: Parallel` | after a power cut broker 0 may have to wait for data that only broker 2 has |
| No two brokers on one machine | anti-affinity | three copies on one machine are one copy |
| At most one broker away | `maxUnavailable: 1` | three copies, two required |
| Java heap 40 % of the memory | `MaxRAMPercentage=40` | the page cache is where the messages are; the heap only holds requests |
| Broker session 9 s, lag limit 10 s | | a false alarm moves leaders for thousands of partitions; locally 3 s and 2 s make the demo quick |
| No autoscaling | | a new broker is empty and gets no partitions by itself; scaling is a planned move, not a reaction |

The secret `message-queue-secrets` with `client-secret`, `cluster-secret` and `admin-token` must exist before.

## A new version

1. The pod gets SIGTERM. The broker tells the controller that it leaves; its partitions have new leaders before the process ends.
2. It flushes its logs, saves the high watermarks and stops.
3. The new pod opens the logs. It scans one segment per partition, follows, and joins the in-sync sets again.
4. Kubernetes looks only at readiness. Before the next broker is restarted, `queue_under_replicated_partitions` must be 0 on all brokers. For a large cluster this needs an operator or a
   script around the rollout; see the [runbook](15-runbooks.md).

Leadership goes back to the first replica of each partition after the broker has been up for a while (10 s locally, 5 minutes in the cluster files).
