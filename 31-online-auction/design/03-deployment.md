# 03 Deployment

## On this computer

```mermaid
flowchart TB
  subgraph Docker[Compose project online-auction, 1472 MB at most]
    a1[auction-1<br/>384 MB] --> pg[(postgres<br/>384 MB)]
    a2[auction-2<br/>384 MB] --> pg
    a1 --> rd[[redis<br/>64 MB]]
    a2 --> rd
    a1 --> st[settlement<br/>256 MB]
    a2 --> st
    st --> pg
  end
  U[Browser, curl, load test] -->|22181| a1
  U -->|22182| a2
  U -->|22183| st
```

| Port on 127.0.0.1 | Container |
|---|---|
| 22132 | PostgreSQL, databases `auction` and `settlement` |
| 22179 | Redis |
| 22181, 22182 | The two auction nodes, each with the small web page |
| 22183 | The settlement service (internal in production) |

There are two auction nodes on purpose. With one, a mistake that only shows between nodes would stay hidden. There is no load balancer in front, so that you can choose the node yourself.

## In production

`deploy/k8s` has a base and two overlays. `kubectl kustomize deploy/k8s/overlays/prod` renders them; they were not applied to a cluster.

- **auction-service**: 3 to 20 pods, spread over zones, 1 GiB each. The autoscaler looks at the processor. More pods help with many auctions and viewers, not with one hot auction.
- **settlement-service**: 2 pods. It has little to do, but should not be away.
- **Ingress**: buffering is off, so that live events pass at once. The read timeout of 60 s is longer than the heartbeat of 15 s. `/actuator` leads nowhere from outside.
- **Network policies**: the settlement service accepts connections from the auction service and from monitoring only.
- **PostgreSQL**: a managed service or an operator, with a synchronous standby in another zone. A confirmed bid must survive the loss of a machine. That adds the way to the standby and back to each commit; batches make this
  cheap, because many bids share one commit.
- **Redis**: one small instance without a disk.

## A new version without a gap

1. A new pod starts and becomes ready when it reaches the database.
2. The old pod gets the stop signal, waits 10 s until the load balancer has forgotten it, and then ends its live streams at once. Browsers reconnect after 2 s, to another pod.
3. Requests that are running finish. A mailbox is emptied, because each waiting request holds a bid in it.
4. Jobs stop in the middle without harm: a transaction rolls back, and a lease runs out.

Changes of the schema follow "add first, remove later". The old and the new version run side by side for some minutes, and both must be able to work with the table.

## Settings

| Variable | Meaning | Default |
|---|---|---|
| `AUCTION_TOKEN_SECRET` | Signs tokens and aliases, 32 characters or more | none: the service does not start |
| `AUCTION_HANDOVER_SECRET` | Signs orders, the same value in both services | none |
| `AUCTION_DEV_TOKENS` | Allows `/v1/dev/tokens` | `false` |
| `AUCTION_MAX_BATCH` | Bids in one transaction | 64 |
| `DB_URL`, `DB_USER`, `DB_PASSWORD`, `DB_POOL` | Database | pool of 12 |
| `REDIS_URI`, `SETTLEMENT_URL` | The neighbours | localhost |
| `SETTLEMENT_RETRY_WAIT` | Wait after a refused card | 1 h (2 s in compose) |
