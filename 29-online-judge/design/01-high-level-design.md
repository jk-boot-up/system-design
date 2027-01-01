# High-level design

An online judge takes a program from a stranger, runs it, and says whether it solves a problem. Everything interesting follows from one sentence: **the input of
this system is code, and the author may be hostile.**

## The parts

```mermaid
flowchart LR
  P[People<br/>browser] -->|HTTPS, signed token| J[judge-service<br/>API, queue, verdicts, boards]
  J --> D[(PostgreSQL<br/>queue, results, test data)]
  subgraph R1[Runner 1]
    A1[Agent<br/>network, starts nothing] <-->|socket file| S1[Sandbox<br/>starts programs, no network]
  end
  subgraph R2[Runner 2]
    A2[Agent] <-->|socket file| S2[Sandbox]
  end
  A1 -->|claim, heartbeat, result| J
  A2 -->|claim, heartbeat, result| J
  J -.->|desired runners| H[Autoscaler]
  H -.-> R2
```

| Part | Does | Never does |
|---|---|---|
| **judge-service** | Accepts submissions, orders the work fairly, collects results into one verdict, keeps contest boards, compares programs for copies | Run or compile anything |
| **PostgreSQL** | Holds everything that must survive: submissions, the queue, results, test data, boards | |
| **Agent** | Claims a task, fetches test data, sends program and input to its sandbox, compares output with the expected answer, reports | Start a program |
| **Sandbox** | Compiles and runs one program at a time inside a locked container | See the network, a password, or an expected answer |

A **runner** is one agent with one sandbox. They share nothing but a socket file on a small volume. The split is the most important line in the drawing: the side with the
network has no hostile code, and the side with the hostile code has no network. A program that broke through every wall of the sandbox would find a container without
addresses, without secrets and without the answers to the tests (see [decision record 0002](adr/0002-agent-and-sandbox.md)).

## The way of a submission

1. **Accept.** `POST /api/v1/submissions` stores the program and one `COMPILE` task in one transaction and answers 202. The idempotency key makes a repeated request harmless.
2. **Compile.** Any free runner claims the task. The compiler runs inside the sandbox too: a source file can attack a compiler. The class files go back to PostgreSQL.
3. **Fan out.** The tests are cut into tasks of five. Several runners can work on one submission at the same time.
4. **Run.** For each test the sandbox starts a fresh process, feeds it the input, and returns the facts: exit code, processor time, memory, output, and why it stopped. The agent turns
   facts into a verdict for that test.
5. **Decide.** The verdict is that of the **lowest failing test**, whichever runner was faster. A failure cancels all work above it.
6. **Tell.** The person waits in a long poll and is woken by a PostgreSQL notification; in a contest the same transaction rewrites their cell on the board.

## The hard parts, and where they are solved

| Question | Answer here | Where |
|---|---|---|
| How is a hostile program held? | Nine independent walls, checked by the supervisor at every start | [Security](12-security-design.md), [0001](adr/0001-container-as-the-cage.md) |
| Who runs next? | Start-time fair queueing, one flow for each person, contests weigh four times as much | [0004](adr/0004-fair-queueing.md) |
| What if a runner dies? | A lease of 15 seconds, and an attempt number that fences off late results | [Sequences](05-sequence-diagrams.md) |
| What if a program kills every runner it meets? | Three attempts, then "internal error", which costs the contestant nothing | [States](07-state-diagrams.md) |
| Is the time measured fair on a busy machine? | Processor time decides, not the clock; a near miss is run again and the best run counts | [0005](adr/0005-processor-time.md) |
| How many runners are needed? | Waiting work divided by the promised waiting time | [0003](adr/0003-queue-in-postgresql.md), [Capacity](14-capacity-and-performance.md) |

## Requirements

**Functional.** Publish problems with tests; accept Java and Python programs; give one of eight verdicts with time and memory; run contests with a board, a freeze and a reveal; correct a
wrong test and judge again; report programs that look copied.

**Not functional.** No submission may affect another one or the host. No accepted submission is lost. The same program gets the same verdict, however many runners share it. A person who
sends one program is not held up by a person who sends sixty. The error rate of the judge itself is visible and never costs a contestant a penalty.

**Left out on purpose.** Interactive problems (the program talks to the judge), special checkers written by problem authors (they would be a second kind of untrusted code), more than two languages,
teams, and a login service: a signed token stands in for it.

## Consistency

PostgreSQL is the only store, so accepting a program and queueing its work are one transaction; no outbox and no second system that could disagree. Boards may be one second old. The signal that wakes
waiters is a hint: if it is lost, the waiter looks by itself within two seconds.
