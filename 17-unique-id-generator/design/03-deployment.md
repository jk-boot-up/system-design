# Deployment

## On this computer
```mermaid
flowchart TB
  subgraph Host["your computer, 127.0.0.1 only"]
    T["terminal, load test"]
  end
  subgraph Compose["compose project unique-id-generator, at most 896 MB"]
    A["id-1 · 320 MB<br/>port 20781"]
    B["id-2 · 320 MB<br/>port 20782"]
    P[("postgres · 256 MB<br/>port 20732")]
    X[("bench-postgres · 512 MB<br/>port 20733<br/>only for the index benchmark")]
  end
  T --> A & B
  A & B --> P
  T -.-> X
```

`./run.sh up` builds the image and starts the stack; `./run.sh down` removes it with its data. The local stack differs from production on purpose in four settings:

| Setting | Local | Production | Why |
|---|---|---|---|
| `IDS_LEASE` | 20 s | 60 s | So the end of a window can be watched in a demonstration |
| `IDS_RENEW_EVERY` | 3 s | 10 s | Fits the shorter window |
| `IDS_LAB` | true | false | Lets a test move the clock of a node |
| Keys | in the compose file | from a secret | Nothing local is worth protecting |

## In Kubernetes
`deploy/k8s/base` with the overlays `dev` (one pod) and `prod` (three to twelve pods).

- **A Deployment, not a StatefulSet.** A pod gets its worker number from the database, so it needs no fixed name. New pods can start before old ones have ended.
- **Spread over machines and zones.** A wrong clock belongs to a machine. Pods on different machines do not share it.
- **Readiness does not include the database.** All pods share it. If it were part of the check, a database outage of ten seconds would take all pods out of the load
  balancer at once, although every one of them could go on working.
- **A pod gives its number back when it ends**: ten seconds for the load balancer to notice, up to fifteen for running requests, then the release. If it is killed
  instead, the number rests until the window ends, and nothing else happens.
- **No processor limit**, only a request: throttling would appear as latency.

## Rollout
Pods are replaced one at a time, with one extra. During a rollout of twelve pods, at most 13 numbers are in use and at most 24 are resting, of 1024. A change of the
*layout* (bits, zero of the time) cannot be rolled out like this: old and new nodes would give equal numbers to different things. It needs a new kind of identifier with
values above all old ones.

## Configuration
| Variable | Default | Meaning |
|---|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | local values | Must contain `connectTimeout` and `socketTimeout`; without them a frozen database blocks the keeper |
| `IDS_LEASE` | 60s | At least three times the renewal interval, or the node does not start |
| `IDS_RENEW_EVERY` | 10s | |
| `IDS_OPERATOR_KEY` | empty | Empty closes the operator endpoints |
| `IDS_CODE_KEYS` | empty | `A=secret,B=secret`; the last letter makes new codes |
| `LOG_FORMAT` | ecs | Structured logs; empty for plain text |
| `IDS_LAB` | false | Never true outside a laboratory |
