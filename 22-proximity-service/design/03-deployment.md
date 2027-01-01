# Deployment

## On this computer

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--on-this-computer.dark.svg">
  <img alt="On this computer diagram" src="diagrams/deployment--on-this-computer.light.svg">
</picture>

`./run.sh up` builds two images and starts six containers. The memory limits add up to 512 + 384 + 352 × 2 + 320 + 80 = 2,000 MB. The first places node to come up fills the empty table with
200,000 generated places (`COPY` in one transaction); the other one waits for a lock and then finds them there.

Two nodes of each service, because one would hide the interesting part: how a change reaches the *other* node.

## In Kubernetes

`deploy/k8s` holds a base and the overlays `dev` (one pod each) and `prod`. The files are rendered in the checks and in the workflow; they have not been applied to a cluster.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--in-kubernetes.dark.svg">
  <img alt="In Kubernetes diagram" src="diagrams/deployment--in-kubernetes.light.svg">
</picture>

| Setting | Value | Why |
|---|---|---|
| Start-up limit, places | 150 × 2 s = 5 minutes | The index is loaded before the pod is ready |
| Rolling update | one more pod, none less | A places pod is useless for its first seconds; a friends pod sends its phones to the others |
| Scale down | one pod every 2 minutes, after 10 quiet minutes | Each stopped friends pod makes its phones reconnect |
| Grace period, friends | 60 s | Close all connections with a reason, then stop |
| Liveness | the process only, never the stores | Restarting a node does not repair a database; it only throws away a good index |
| Redis | two installations | The details cache may evict what it likes; the positions hold the epochs, which must not be evicted |
| Network policy | in from the gateway and monitoring; out to the data namespace and DNS | A stolen process cannot call out |

## Configuration

| Variable | Default | Meaning |
|---|---|---|
| `PLACES_INDEX` | `cells` | `cells`, `geohash` or `quadtree` |
| `DB_READ_URL` | empty | Replica for the feed and the details; empty means the primary |
| `PLACES_SEED` | 0 | Generated places for an empty table; compose sets 200,000 |
| `PLACES_COMPARE` | `false` | The cell explorer and `/api/v1/compare`; builds three more copies of the index |
| `PLACES_TOKEN_SECRET`, `FRIENDS_TOKEN_SECRET` | none | At least 32 characters, otherwise the service does not start |
| `PLACES_DEV_TOKENS`, `FRIENDS_DEV_TOKENS` | `false` | Give tokens to anybody: local use only |
| `FRIENDS_ORIGINS` | the local page | Websites that may open the WebSocket |

## Order of a release

1. The database migration, which must work with the running version too (add first, remove one release later).
2. One pod of the new version; look at errors and at `places.index.age.seconds` for ten minutes.
3. The rest, one by one. To go back, put the old version in place: nodes keep nothing that a restart would lose.
