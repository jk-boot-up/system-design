# 08 Class diagrams

## auction-service

```mermaid
classDiagram
  class BidRules {
    +place(Auction, bidder, max, now) Decision
    +close(Auction, now) Optional~Auction~
    +cancel(Auction, now) Optional~Auction~
  }
  class PriceGuard {
    +refuse(AuctionView, bidder, max)$ Optional~BidResult~
  }
  class Mailboxes~K,C,R~ {
    +submit(K, C) CompletableFuture~R~
  }
  class BiddingService {
    +place(auctionId, bidder, max, key) BidResult
  }
  class Endings {
    ~endIfDue(Auction, now) Optional~Auction~
    +closeDue(limit) List~Auction~
  }
  class OutboxRelay {
    +relaySettlements(limit) int
    +relayNotices(limit) int
  }
  class LiveHub {
    +watch(auctionId, snapshot, encoder, sink)
    +announce(AuctionView)
    +offer(AuctionView)
  }
  class LiveBus {
    <<interface>>
  }
  class TimeSource {
    <<interface>>
    +now() Instant
  }
  class HandoverClient {
    <<interface>>
  }
  BiddingService --> PriceGuard
  BiddingService --> Mailboxes
  BiddingService --> BidRules
  BiddingService --> Endings
  BiddingService --> TimeSource
  BiddingService --> LiveHub
  Endings --> BidRules
  Endings --> AuctionStore
  Endings --> OutboxStore
  BiddingService --> AuctionStore
  OutboxRelay --> OutboxStore
  OutboxRelay --> HandoverClient
  LiveHub --> LiveBus
  RedisLiveBus ..|> LiveBus
  DatabaseClock ..|> TimeSource
  HttpHandoverClient ..|> HandoverClient
```

| Package | Contains | May know |
|---|---|---|
| `core` | Rules, steps, guard, mailboxes. Plain Java without a framework | Nothing else |
| `live` | Hub and bus | `core` |
| `store` | All SQL, the database clock | `core` |
| `service` | Transactions and jobs | all of the above |
| `api` | HTTP, tokens, problem details | `service` |

The three interfaces are the places where tests put something else: a clock that can be moved, a settlement service that is down, a bus that loses messages.
