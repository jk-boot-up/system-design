# 03 Deployment

## On this computer
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--on-this-computer.dark.svg">
  <img alt="On this computer diagram" src="diagrams/deployment--on-this-computer.light.svg">
</picture>
The default stack is 3 × 256 + 2 × 320 + 192 = **1,600 MB**. With the fourth node and the load generator it is 2,112 MB. All ports are bound to 127.0.0.1.

| Host port | What |
|---|---|
| 20601–20604 | Redis protocol of cache-1 to cache-4 |
| 20611–20614 | Health, `/cluster`, `/metrics` of the same nodes |
| 20621, 20622 | The two catalogue services |
| 20632 | PostgreSQL |

A client on the host can talk to one node (`redis-cli -p 20601 -a …`), but not follow a `MOVED`, because the map contains the names inside the network. That is why the load generator runs in a container.

A node has a heap of 60 % of 256 MB, about 154 MB, for 64 MB of entries. The rest is for buffers, for the sketch, and for the garbage collector to work in.

## In Kubernetes
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--in-kubernetes.dark.svg">
  <img alt="In Kubernetes diagram" src="diagrams/deployment--in-kubernetes.light.svg">
</picture>

| Choice | Reason |
|---|---|
| StatefulSet | The name of a node decides its arcs on the ring. A pod with a random name would be a new node after each restart, and its keys would move |
| Headless service, also for pods that are not ready | Clients need each pod. Nodes must find each other before they can be ready |
| All pods start at once | The voters wait for each other |
| `maxUnavailable: 1` and 60 seconds between two pods | A node must be filled before the next one goes, or a value loses both of its places |
| No two nodes on one machine | The same reason |
| No autoscaling of the nodes | Each change moves data. Capacity of a cache is planned, not reacted to |
| Memory limit equal to the request | A cache uses all it may; the machine must not evict it for that |
| ZGC instead of the serial collector | A 9.6 GB heap would stop for seconds with the serial one |

`kubectl kustomize deploy/k8s/overlays/dev` and `overlays/prod` both render. They were not applied to a cluster here.

## Changing the version
Kubernetes sends SIGTERM. The node tells the voters that it leaves, stops answering, is taken off the map within a ping, hands its entries to the new owners, and exits. Readers are served by the copy for that moment. The new process has the same name, gets the same arcs and is filled. Upgrade the nodes before the clients, because a node understands old clients, while an old node does not know new commands.

To change the **voters**, change `CLUSTER_VOTERS` on all nodes and restart them one by one, replacing at most one voter at a time: any majority of the old list and any majority of the new one then still share a node.
