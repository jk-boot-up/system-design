# Classes

## judge-service

```mermaid
classDiagram
  class JudgeService { submit() claim() heartbeat() result() release() sweep() rejudge() }
  class ContestService { create() register() board() reveal() similar() }
  class QueueStore { add() claim() extend() giveBack() cancelChunksAfter() }
  class JudgeStore { submissions, tests, results, cells }
  class Signals { awaitWork() watch() }
  class TestPlan { split() decide() }
  class FairShare { add() next() }
  class Scoreboard { cell() rank() }
  class Fingerprints { of() similar() }
  class RunnerPlan { desired() }
  JudgeService --> QueueStore
  JudgeService --> JudgeStore
  JudgeService --> Signals
  JudgeService --> TestPlan
  JudgeService --> Scoreboard
  ContestService --> Scoreboard
  ContestService --> Fingerprints
  ContestService --> JudgeStore
  QueueStore ..> FairShare : same rule in SQL
```

Everything in `core` is plain Java without Spring and without a database, which is why the tests can try thousands of random orders in a second.

## Runner

```mermaid
classDiagram
  class Agent { loop() keepLease() deliver() }
  class TaskRunner { work(task) }
  class BlobCache { get(sha256) }
  class SandboxClient { compile() load() run() }
  class Sandbox { main loop }
  class Preflight { openWalls() }
  class Cage { compile() load() run() reset() }
  class Processes { usage() killAll() }
  class Classifier { classify() }
  class RerunPolicy { again() better() }
  class Checker { matches() }
  Agent --> TaskRunner
  TaskRunner --> SandboxClient
  TaskRunner --> BlobCache
  TaskRunner --> Classifier
  TaskRunner --> RerunPolicy
  TaskRunner --> Checker
  SandboxClient ..> Sandbox : socket file
  Sandbox --> Preflight
  Sandbox --> Cage
  Cage --> Processes
```

One jar holds both halves because they share the wire format. The supervisor's half uses nothing but the JDK: the less code runs beside a hostile program, the smaller the target.
