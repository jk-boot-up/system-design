# Class diagrams

## Core, without a framework
```mermaid
classDiagram
  class IdLayout {
    +tick(ms, sequence) long$
    +compose(tick, worker) long$
    +parse(id) Parts$
    +lowestAt(time) long$
  }
  class WorkerWindow {
    -worker int
    -epoch long
    -until volatile long
    -lastTick AtomicLong
    ~take(count, clock, drift) long
    +extendTo(until)
    +seal() long
  }
  class SnowflakeGenerator {
    -clock IdClock
    -window volatile WorkerWindow
    +next(count) Batch
    +tryNext(count) Batch
    +open(window)
    +close() long
  }
  class UuidV7Generator {
    -last AtomicLong
    -random RandomGenerator
    +next(count) UUID[]
  }
  class SegmentAllocator {
    -current Segment
    -spare CompletableFuture
    -step long
    +next(count) long[]
  }
  class PublicCode {
    -keys Map
    +encode(id) String
    +decode(code) long
  }
  class RangeSource {
    <<interface>>
    +reserve(tag, size) IdRange
  }
  SnowflakeGenerator --> WorkerWindow
  WorkerWindow ..> IdLayout
  SegmentAllocator --> RangeSource
```

## Lease, series and HTTP
```mermaid
classDiagram
  class LeaseStore {
    <<interface>>
    +acquire(owner, leaseMs) Lease
    +renew(worker, epoch, leaseMs) Renewal
    +release(worker, epoch, lastUsed)
  }
  class LeaseKeeper {
    -lastUsed long
    +tick() Outcome
    +stop()
    +clockOffsetMs() long
  }
  class LeaseRunner {
    +start()
    +stop()
  }
  LeaseStore <|.. PostgresLeaseStore
  LeaseStore <|.. MemoryLeaseStore : tests
  LeaseKeeper --> LeaseStore
  LeaseKeeper --> SnowflakeGenerator
  LeaseRunner --> LeaseKeeper
  NumberSeries --> SegmentAllocator
  RangeSource <|.. PostgresSeriesStore
  IdController --> SnowflakeGenerator
  IdController --> UuidV7Generator
  IdController --> NumberSeries
```

`LeaseKeeper` decides and `LeaseRunner` keeps time. Because of this split the simulation can call `tick()` whenever it likes, without a thread and without waiting.
