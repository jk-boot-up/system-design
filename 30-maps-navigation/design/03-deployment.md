# Deployment

## On this computer

`./run.sh up` builds one image and starts seven containers in the project `maps-navigation`. All ports are bound to 127.0.0.1.

| Container | Memory limit | Port | Task |
|---|---|---|---|
| navigation-1, navigation-2 | 352 MB each | 22081, 22082 | Routes, tiles, page |
| traffic | 320 MB | 22083 | Positions, matching, speeds, closures |
| fleet | 256 MB | 22084 | 250 simulated drivers |
| kafka | 448 MB | 22092 | The log, one broker |
| postgres | 160 MB | 22032 | Usual speeds, closures, arrivals |

Together 1,888 MB. The Java containers use the serial collector: with heaps of 150 to 210 MB it needs the least memory beside the heap, and its pauses stay short.

```mermaid
flowchart TB
  B[Browser] --> N1[navigation-1 :22081] & N2[navigation-2 :22082]
  F[fleet :22084] --> N1
  F --> T[traffic :22083]
  T <--> K[(kafka :22092)]
  K --> N1 & N2
  T <--> P[(postgres :22032)]
  P --> N1 & N2
```

The navigation nodes wait for nobody at start. The traffic node waits for Kafka and PostgreSQL to be healthy, but would also survive starting too early: its workers try again.

## In Kubernetes

`deploy/k8s` has a base and two overlays, `dev` and `prod`. They were rendered with `kubectl kustomize` and not applied to a cluster.

- **navigation**: three nodes or more over three zones; grows with processor load at 50 %. The threshold is low because a new node prepares the map before it helps.
- **traffic**: two nodes. More than four are useless while the topics have four partitions.
- A startup probe with patience for five minutes; liveness never looks at Kafka or PostgreSQL.
- Containers run without root, with a read-only file system and without a Kubernetes token.
- Network policy: in only from the edge namespace, out only to the data namespace and to name resolution.

## A new edition of the map

Ids of roads belong to an edition, so nodes with different editions must not exchange speeds. Messages carry the edition, and a node ignores those of another one. The switch:

1. Write the usual speeds for the new edition into the table; its key contains the edition.
2. Start traffic nodes with the new edition beside the old ones, under other group names.
3. Roll the navigation nodes. Each reads only speeds of its own edition; a page that is open keeps asking for old tiles, which the delivery network still has.
4. Stop the old traffic nodes.

Step 2 needs one more setting than the code has today: the group names are fixed. In this repository a new edition therefore means a short time without live traffic.
