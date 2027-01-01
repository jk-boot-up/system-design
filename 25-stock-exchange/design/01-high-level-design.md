# High-level design

## 1. The idea in five sentences

All orders go through one door and get a number. One thread applies them, one after the other, to order books in memory. The numbered commands are written to a journal on two
machines before anybody hears the outcome. Because the thread is deterministic, the journal is enough to build the same state again, after a crash or on a second
machine. Everything that people look at, such as charts and histories, is computed from the events and may be a little late.

## 2. Parts

```mermaid
flowchart TB
  subgraph gateway[exchange-gateway, Spring Boot, any number]
    REST[REST and live stream] --- LINK[engine link]
    PROJ[projector]
  end
  subgraph primary[engine, primary]
    DOOR[door ring] --> ENG[engine thread: number, risk, match]
    ENG --> JR[journal ring] --> J[(journal file)]
    ENG --> ER[event ring] --> PUB[publisher]
    PUB --> EF[(event file)] --> FEED[feed thread]
  end
  subgraph standby[engine, standby]
    SJ[(journal file)] --> SE[same engine code]
  end
  LINK --> DOOR
  J --> SJ
  SJ -. confirmed .-> PUB
  FEED --> LINK
  FEED --> PROJ --> DB[(PostgreSQL)]
  primary -. who leads .- DB
  standby -. who leads .- DB
```

| Part | Task | Why it is separate |
|---|---|---|
| `matching-engine` | Order, check, match, store, replicate | It must be predictable. No framework, one library (the database driver, used only to ask the witness) |
| `exchange-gateway` | HTTP, tokens, public books in memory, history tables, live stream | It must be convenient, and it may be restarted or multiplied at any time |
| PostgreSQL | The witness row and the history | Two small jobs in one database here; in production two databases, because they have different owners |

## 3. The path of an order

1. The gateway checks the token and the form of the request, and sends 64 bytes to the primary.
2. The network thread takes a **ticket** in the door ring. From here on the place of the order is fixed.
3. The engine thread gives the next sequence number and the time, puts the command into the journal ring, and applies it: repeated? allowed by the risk rules? matches what?
4. The events go into the event ring. Nobody outside sees them yet.
5. The journal thread writes the batch and forces it to the disk. The replicator sends the same bytes to the standby, which forces them too and confirms.
6. The publisher sees that the commit number has passed the command, appends the events to the event file, and sends private reports.
7. The feed thread sends the events to the gateways. The gateway completes the waiting HTTP request.

Steps 2 to 4 take microseconds. Step 5 takes milliseconds and decides the latency. Since step 3 does not wait for step 5, it does not decide the throughput.

## 4. Inside the core

One `MatchingEngine` holds all instruments:

- **Order pool**: 524,288 slots in parallel arrays (id, account, price, open quantity, next, previous).
- **Book side**: for each price the first and last slot, the total quantity and the number of orders; a bitmap of three stages that finds the best price.
- **Order index**: a flat hash table from order id to slot.
- **Accounts**: money and shares of each account, and how much of each is reserved.
- **Dedup window**: the outcome of the last 262,144 client order ids.

| Operation | Steps |
|---|---|
| Add to a level | constant: append to a linked queue |
| Cancel by id | constant: look up, unlink |
| Best price after a level became empty | constant: at most three bit instructions |
| Match against *k* resting orders | *k* times constant |
| Fill-or-kill check | as many resting orders as are needed to fill it |

## 5. Failure, in short

| What breaks | What happens |
|---|---|
| Primary process | The standby hears nothing for 1.5 s, raises the epoch at the witness, and leads. Gateways find it by trying both addresses and send unanswered commands again |
| Standby process | The primary waits for 1 s, asks the witness to go on alone, and continues. Orders in that second are late, not lost |
| The line between them | As above: normally the primary wins. Only one of them can |
| Witness | Nothing, as long as both nodes are well |
| Gateway | Another gateway answers. Members repeat with the same client order id |
| History database | Orders and live prices go on. Past orders are unavailable, then late, then complete |
| A disk write on the primary | The node ends itself. A half-working node would be worse |
| A bug that makes the nodes differ | The digests differ; the standby stops and never leads |

The [sequence diagrams](05-sequence-diagrams.md) show the first three step by step.

## 6. Consistency

| Question | Answer |
|---|---|
| Is the order of commands the same for everybody? | Yes. There is one sequence, and both nodes have it |
| May I see a trade that is later undone? | No. An event is visible only after it is on both disks (or on one, if the primary officially works alone) |
| Do I see my own order in the history at once? | Usually within milliseconds. With `minSeq` from the answer, the request waits until it is there |
| Is the live book exact? | It is exact for the event number it carries. It is shown at most ten times a second |

## 7. Why there is no message broker

The event file already is an ordered log with positions, and the exchange cannot run without it. A broker between engine and gateways would add a second log with the
same content, another trip and another part that can fail. When many teams want the events, one bridge can copy them to a broker. See
[the decision](adr/0006-feeds-are-positions-in-a-file.md).
