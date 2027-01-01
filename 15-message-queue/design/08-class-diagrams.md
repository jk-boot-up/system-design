# 08 Classes

The parts that decide something (`ControllerState`, `ConsumerGroup`, `StickyAssignor`, `Placement`) know neither time nor network. The clock comes in as an argument. That is why a test can
run years of crashes through them in a second.

## The log

```mermaid
classDiagram
  class PartitionLog {
    +appendAsLeader(batch, epoch) Appended
    +appendAsFollower(batches)
    +read(offset, maxBytes, upTo) LogSlice
    +flushTo(offset)
    +truncateTo(offset)
    +applyRetention(limit)
    +compact(limit)
  }
  class Segment {
    +append(batches)
    +find(offset) Found
    +recover()
    +seal()
  }
  class SparseIndex {
    +floorPosition(offset)
    +positionBeforeTime(time)
  }
  class ProducerStates {
    +check(batch) Verdict
  }
  class LeaderEpochs {
    +endOf(epoch) EpochEnd
  }
  PartitionLog o-- "1..*" Segment
  Segment --> SparseIndex
  PartitionLog --> ProducerStates
  PartitionLog --> LeaderEpochs
  PartitionLog ..> LogSlice
  LogSlice --> Segment : keeps the file open
```

## A broker

```mermaid
classDiagram
  class Broker {
    -view ClusterView
    -handle(api, body)
  }
  class Server {
    one reader and one writer thread per connection
  }
  class Replica {
    +produce(batch, acks)
    +readCommitted(offset)
    +readAsReplica(...)
    +apply(state) Role
    highWatermark
  }
  class ReplicaFetcher {
    one per other broker
  }
  class GroupCoordinator {
    +heartbeat(...)
    +commit(...)
  }
  Broker --> Server
  Broker o-- "many" Replica
  Broker o-- "n-1" ReplicaFetcher
  Broker --> GroupCoordinator
  Replica --> PartitionLog
  ReplicaFetcher ..> Replica : appends
  GroupCoordinator o-- "many" ConsumerGroup
  GroupCoordinator ..> Replica : positions
```

## The controller

```mermaid
classDiagram
  class Controller {
    lock, network, timer
  }
  class ControllerState {
    +heartbeat(node, now)
    +tick(now)
    +alterInSync(...)
    +createTopic(wish)
  }
  class MetadataJournal {
    +append(change) offset
    +replay()
  }
  Controller --> ControllerState
  ControllerState ..> MetadataJournal : every change, before it is visible
  MetadataJournal --> PartitionLog
```
