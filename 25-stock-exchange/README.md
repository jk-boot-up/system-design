# Stock exchange

Members send orders; the exchange brings buyers and sellers together, strictly by price and then by time. All orders go through one door, get one number, and are applied by one thread to
books in memory. Every command is on two disks before anybody hears the outcome. If one machine dies, the other one goes on after about two seconds with every confirmed order.

Written by hand, with the JDK only: the order book, the ring buffers, the journal, the replication, the takeover and the latency histogram. The gateway around it uses Spring Boot 4.2 and PostgreSQL 18.

| Read | |
|---|---|
| [Animated walkthrough](design/walkthrough/index.html) | The system in motion, read aloud |
| [Specification](design/SPEC.md) · [Design documents](design/README.md) · [Decisions](design/adr/README.md) | What is promised, how it works, and why |
| [Interview guide](design/16-interview-guide.md) | The same in 45 minutes |
| [Measured results](tests/performance/results.md) | How fast, on which machine, and what limits it |
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) | What was run; what you need |

## Run it

```bash
./run.sh up      # two engines, gateway, PostgreSQL: 1,216 MB. Then open http://127.0.0.1:21501
./run.sh demo    # price first, then time; what is refused; the same order twice; the primary dies and comes back
./run.sh test    # unit and container tests of both services, and the smoke test
./run.sh load    # orders over the real order port, about two minutes
./run.sh bench   # the matching core alone: one thread, a lock, a ring, collections
./run.sh down    # stop everything and delete its data
```

On the web page, press "Fund this account", send a few orders, and watch the book. Then kill the leading engine and send another one:

```bash
curl -s http://127.0.0.1:21521/state
docker compose -f deploy/compose/compose.yaml kill -s KILL engine-a
```

## What is where

```
25-stock-exchange/
├─ run.sh                       the one command
├─ services/matching-engine     core (book, risk, repeats) · ring · log · net · ha · load
├─ services/exchange-gateway    REST, live stream, web page, history
├─ deploy/compose               the local stack
├─ deploy/k8s                   base, dev and prod for Kubernetes
├─ deploy/observability         Prometheus rules
├─ tests/e2e                    smoke test and demo
├─ tests/performance            load test and results
└─ design                       documents, decisions, diagrams, walkthrough
```

Good places to begin reading the code: `core/MatchingEngine.java`, then `ha/Pipeline.java`, then `ha/Replicator.java`.

## What the tests try

- The fast book against a simple second one written with the collections of the JDK: eight random streams of 60,000 commands, every event equal.
- Money and shares add up, no book is ever crossed, a replay gives the same bytes, 100,000 commands make no garbage.
- A real process killed by the operating system three times while orders pour in; every confirmed order is still known.
- The line between the nodes cut; the witness hidden; the old leader returning with an order nobody confirmed; a standby that computed something else; a leader with a new, empty disk.
- One member floods the door; one member never reads its answers.
- The witness and the history on a real PostgreSQL, with several writers at once.

## What runs on this computer and what does not

| What | Here? | Why not, and what stands in |
|---|---|---|
| Matching, journal, standby, takeover, history, live prices | yes | |
| Two machines | no | Both engines are containers on one computer and share one disk. Killing a process is real; a fire is not. The code does not know the difference |
| A network between two buildings | no | The trip takes some 50 µs here. 100 km would add 1 ms to every order |
| A core for each thread, spinning | no | An engine has seven threads, two engines fourteen; this computer has 8 cores and Docker gets 4. The threads sleep when idle. `IDLE=spin` turns spinning on |
| Kernel bypass | no | It needs special network cards. [The decision](design/adr/0008-ordinary-sockets.md) says what it would change |
| Clocks that agree within a microsecond, arrival times from the network card | no | Special hardware. One network thread and its ticket stand in |
| 100 million commands a day | not as a full day | The files would be 30 GB. Rates and replay were measured with shorter runs, and the day is arithmetic in the [capacity document](design/14-capacity-and-performance.md) |
| Kubernetes | rendered only | A cluster beside the stack does not fit into the 4 GB of the Docker machine. The manifests are checked with `kubectl kustomize` |
