# Deployment

## On this computer

`deploy/compose/compose.yaml`, project `object-storage`. All ports listen on 127.0.0.1 only.

| Container | Memory limit | Port |
|---|---|---|
| postgres | 192 MB | 21432 |
| gateway-1, gateway-2 | 416 MB each | 21401, 21402; health and metrics on 21411, 21412 |
| node-1 to node-7 | 144 MB each | 21421 to 21427 |
| **Together** | **2,032 MB** | |

Zone a has the nodes 1, 2 and 3, zone b has 4 and 5, zone c has 6 and 7. The zones are names in a setting: all seven share one disk. This shows the logic of losing a zone, not the independence of real zones.

The gateways use only 31% of their limit as heap. Classes, compiled code, threads and the compiler need about 200 MB, whatever the size of the heap. In the cluster, where a gateway has 2 GB, the heap gets 60%.

The times are short, so that one can watch: a node is given up after 20 seconds and not after 15 minutes.

## In production

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--in-production.dark.svg">
  <img alt="In production diagram" src="diagrams/deployment--in-production.light.svg">
</picture>

`deploy/k8s` holds a base and the overlays `dev` and `prod`.

- **Storage nodes are three StatefulSets**, one per zone, each with its own disk claims. The zone is fixed by node affinity, and no two storage pods share a machine.
- **The disks are local** (`local-nvme`). Network disks are already replicated; coding on top of them would pay for safety twice.
- **At most one storage pod may be evicted at a time** over all zones. The code survives two losses, and one is reserved for real failures.
- **Rolling out a new node version** is a loss of some seconds per pod. It is far below the 15 minutes until a rebuild, so no data moves. Roll the zones one after another, and wait until
  `objects_repairs_waiting` is zero in between.
- **Maintenance runs in its own pods**, so that a large rebuild and user requests do not share memory.
- **Secrets** (`object-storage-secrets`) come from the secret store of the platform and are not in the repository.
- **PostgreSQL** is expected in the namespace `object-storage-data`, run by an operator with a synchronous standby. It is not part of these files.

The manifests are rendered by the checks here, but no cluster was started on this computer: nine nodes with 4 GB each do not fit in it.
