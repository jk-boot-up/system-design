# Hotel reservation

One room is left for a wanted night, and forty people press "book". Paying takes them minutes, the payment provider sometimes gives no answer, and some guests who book will
never arrive. This system sells rooms by night, holds them while a guest pays, never sells one twice by accident, and overbooks only on purpose.

**[Watch the animation](design/walkthrough/index.html)** · [Specification](design/SPEC.md) · [Interview guide](design/16-interview-guide.md) · [Decision records](design/adr/README.md) · [All documents](design/README.md)

## The design in short

- **One counter row per room type and night.** A stay adds one to each of its nights, in date order, in one transaction, and only where the limit allows it: `UPDATE … WHERE held + sold + n <= sell_limit`.
- **Counting is enough.** If no night has more stays than rooms, everybody fits into one room for the whole stay, as long as room numbers are given at check-in. A test checks it against 3,000 random hotels.
- **No transaction waits for the payment provider.** No answer means "unknown": the room stays taken until the provider has settled the payment key.
- **Search may be 30 seconds old; booking may not.** Search reads Redis, booking never does.
- **Every "today" is the hotel's.** Nights are dates, deadlines are instants, and the hotel's day ends at six in the morning.
- **The books are checked.** One statement compares all counters with all reservations: every minute, after every container test, and at the end of the smoke test.

## Run it

```bash
./run.sh up      # builds and starts two nodes, PostgreSQL, Redis and a payment simulator
./run.sh demo    # tells the story in the terminal and checks every claim, also with the provider and Redis stopped
./run.sh test    # unit and container tests
./run.sh load    # load test, a little over a minute
./run.sh down    # stops everything and removes its data
```

Needs Docker and Java 25; see [PREREQUISITES](PREREQUISITES.md). The stack may use 1,376 MB of memory.

What the demo shows: forty guests and three rooms · the same race without protection · the same request twice · the money moved, but the answer was lost · cancelling · search after a booking ·
the provider is down · Redis is down · the books balance.

Try it by hand:

```bash
T=$(curl -s -X POST localhost:21681/api/v1/dev/token -H 'Content-Type: application/json' -d '{"name":"anna"}' | python3 -c 'import json,sys;print(json.load(sys.stdin)["token"])')
curl -s "localhost:21681/api/v1/search?city=Lindenau&checkIn=$(date -v+30d +%F)&checkOut=$(date -v+33d +%F)" | python3 -m json.tool | head -20
curl -s -X POST localhost:21681/api/v1/dev/race -H 'Content-Type: application/json' -d '{"strategy":"UNPROTECTED","rooms":3,"racers":100,"nights":1}'
```

(`date -v` is for macOS; on Linux use `date -d '+30 days' +%F`.)

## What is where

| Folder | Content |
|---|---|
| `services/reservation-service` | The service: `core` (rules without a framework), `inventory` (four ways to take a room), `booking`, `search`, `payments`, `events`, `lab` |
| `services/payment-simulator` | A payment provider that can be slow, absent or restarted; plain JDK |
| `deploy/compose`, `deploy/k8s` | This computer, and a cluster |
| `tests/e2e`, `tests/performance` | The checked story, the load test and its [results](tests/performance/results.md) |
| `design` | Documents, decision records and the animation |

## What runs on this computer and what does not

| Part | Here? | Why not, and what stands in for it |
|---|---|---|
| Two nodes, PostgreSQL, Redis, payment provider | Yes | |
| All races and failures of the specification | Yes | |
| 20,000 hotels with 36.5 million nights | No | The table would load, but with its key it is about 6.3 GB, and PostgreSQL has 320 MB here. 40 invented hotels with 21,600 nights stand in; the row that is fought over is the same |
| 4,000 searches a second for hours | No | The load generator shares the processor with the system it measures |
| A standby database in another zone, and switching to it | No | It needs machines that fail separately. Described in [deployment](design/03-deployment.md) and the [runbooks](design/15-runbooks.md) |
| Two regions | No | 80 ms between them is distance. The guide explains why each hotel keeps one home region |
| The Kubernetes manifests | Rendered only | A cluster next to the stack does not fit in 4 GB. `kubectl kustomize` checks both overlays |
| A real card provider | No | Needs a contract. The simulator keeps the same promises: one charge per key, and keys that can be closed |

Measured on this computer with two nodes: 1,252 searches or 190 complete bookings a second, and 166 when everybody wants the same two nights. [How and with what limits](tests/performance/results.md).

[STATUS](STATUS.md) says what was run and with what result.
