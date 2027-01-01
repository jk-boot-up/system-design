# High-level design

## The idea in four sentences
An identifier is built from the time, a worker number and a counter, so a node can make it alone. The only thing nodes must agree on is who uses which worker
number for which stretch of time. They agree through one small database row, seconds before they need it. So the database is busy with a few writes a minute,
while the nodes give out millions of identifiers a second.

```mermaid
flowchart LR
  C[Calling services] -->|"POST /v1/ids/snowflake?count=100"| LB[Load balancer]
  LB --> N1[id node<br/>worker 0]
  LB --> N2[id node<br/>worker 1]
  N1 -.->|"reserve time every 10 s"| DB[(PostgreSQL<br/>worker_lease<br/>number_series)]
  N2 -.->|"reserve time every 10 s"| DB
  DB ==>|synchronous| S[(Standby)]
  P[Prometheus] -.-> N1
  P -.-> N2
```

Solid lines are the hot path. Dotted lines happen in the background. No call waits for a dotted line, except the very first number of a series.

## Three ways to an identifier
| Kind | Example | Coordination | Take it for |
|---|---|---|---|
| Snowflake | `132271570944000013` | A worker number and a window, every 10 s | Primary keys of everything that is stored in large numbers |
| UUID version 7 | `019b76da-a800-7000-8000-000000000000` | None | Data that is created offline or merged with foreign data |
| Number series | `1001` | A range, about every 15 s | Numbers that people read, write and say |

Any of the 64-bit identifiers can be shown to strangers as a public code such as `A` and 13 more characters.

## The parts of a node
- **`SnowflakeGenerator` and `WorkerWindow`** give out identifiers. The whole state is one 64-bit number, changed with compare-and-set.
- **`LeaseKeeper`** reserves identifier time in the database: takes a number at the start, moves the window every ten seconds, gives the rest back at the end.
- **`UuidV7Generator`** uses the same trick, one atomic number for time and counter, and adds 62 random bits.
- **`SegmentAllocator`**, one for each series, counts inside a range and fetches the next one early.
- **`PublicCode`** turns a number into a code and back.
- **`IdController`** and **`Problems`** are the HTTP layer.

The first five are plain Java. They know neither Spring nor HTTP, and their clock and random source are passed in, so tests can move time.

## The one difficult thing
Everything about counting is easy, as long as nobody else uses the same worker number for the same millisecond. A lease that says "worker 7 is mine until 10:00:20" does
not guarantee it. The process may look at the clock, find that it is 10:00:19, be frozen for a minute, and then use the number while its successor does too.

So the database row says something else: *identifiers of worker 7 with a time before 10:00:20 are spoken for*. The holder compares this with the time it is about to
write into the identifier. The successor begins exactly there. The two sets of identifiers cannot overlap, even if both processes run at the same moment, and even
if both of their clocks are wrong. A wrong clock now has only one effect: the node cannot find a permitted time and refuses.

## What happens when something breaks
| What breaks | What callers see |
|---|---|
| One node | The load balancer uses the others; its number rests for up to 60 s |
| The database, for less than about 50 s | Nothing |
| The database, for longer | Snowflake: 503. Series: go on until the ranges end. UUID version 7: nothing |
| A clock steps back by up to 50 ms | Nothing |
| A clock steps back further, or far ahead | This node answers 503 for Snowflake; the others work |
| A node freezes for minutes | Its late identifiers are still unique; its next renewal fails, and it takes another number |

## Service or library?
Both are possible, because the core has no framework. A library saves the network round trip, which costs far more than the identifier itself. But then every
instance of every service needs a worker number, and 1024 are soon not enough; and the window logic must exist in every language. A service needs few numbers and is
one place to watch. Its round trip is shared by asking for many identifiers at once. This repository runs the service; for a caller where even a shared round trip
is too much, UUID version 7 from a library is the simplest answer.
