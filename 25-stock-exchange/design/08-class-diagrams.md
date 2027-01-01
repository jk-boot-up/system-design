# Classes

## The core: no thread, no clock, no file

```mermaid
classDiagram
  class MatchingEngine {
    +apply(Command, EventSink)
    +write(DataOutput)
    +read(Rules, DataInput)$
    +digest() long
  }
  class Command { 64 bytes, reused }
  class Event { 80 bytes, reused }
  class BookSide { +best() int; +append(slot); +remove(slot) }
  class PriceBitmap { +atOrAbove(price); +atOrBelow(price) }
  class OrderPool { id, account, price, open, next, prev }
  class Accounts { +check() reason; +settle() }
  class DedupWindow { +find(key); +remember(key, outcome) }
  class LongLongMap { flat hash table }
  class Rules { instruments and limits; +fingerprint() }
  MatchingEngine --> Command : reads
  MatchingEngine --> Event : fills
  MatchingEngine *-- "2 for each instrument" BookSide
  MatchingEngine *-- OrderPool
  MatchingEngine *-- Accounts
  MatchingEngine *-- DedupWindow
  MatchingEngine *-- LongLongMap : order id to slot
  MatchingEngine --> Rules
  BookSide *-- PriceBitmap
  BookSide --> OrderPool
  DedupWindow *-- LongLongMap
```

## Around the core

```mermaid
classDiagram
  class ExchangeNode { role; recover(); lead(); follow() }
  class Pipeline { engine, journal and publisher thread }
  class Replicator { sends the journal, asks the witness }
  class Commit { durable, acked, standbyRequired; +committed() }
  class OrderServer { network thread, feed thread }
  class RecordFile { append, force, read, transfer, truncate }
  class Snapshots
  class Witness { <<interface>> goSolo; inSync; promote }
  class JdbcWitness
  class MpscRing
  class SpscRing
  ExchangeNode *-- RecordFile : journal and events
  ExchangeNode *-- Snapshots
  ExchangeNode *-- OrderServer
  ExchangeNode o-- Pipeline : while it leads
  ExchangeNode o-- Replicator : while it leads
  Pipeline *-- MpscRing : door
  Pipeline *-- "2" SpscRing
  Pipeline --> Commit
  Replicator --> Commit
  Replicator --> Witness
  Witness <|.. JdbcWitness
```

## The gateway

```mermaid
classDiagram
  class OrdersController
  class MarketController
  class EngineGateway { +ask(Command) Outcome; +book(symbol) }
  class Answers { +expect(Command); +on(Event); +unanswered() }
  class EngineLink { one connection to the leader }
  class PublicBook
  class Projector { own feed connection }
  class Projection { +apply(events) next; queries }
  OrdersController --> EngineGateway
  OrdersController --> Projection : history
  MarketController --> EngineGateway
  EngineGateway *-- Answers
  EngineGateway *-- PublicBook
  EngineGateway --> EngineLink
  Projector --> EngineLink
  Projector --> Projection
```

The gateway repeats the byte layout in its own class `Wire` instead of sharing a library with the engine. The layout is a contract like an HTTP interface, and two services
that share code must be released together.
