# 11 System, module and service diagrams

## The system and its surroundings

```mermaid
flowchart LR
  S[Seller] --> X[Online auction]
  B[Bidder] --> X
  V[Viewer] --> X
  X --> P[Payment provider<br/>simulated]
  O[Operator] -->|metrics, runbooks| X
```

## Services

```mermaid
flowchart LR
  subgraph auction-service
    API[HTTP and web page] --> BS[Bidding]
    API --> AS[Auctions]
    API --> LH[Live hub]
    BS --> LH
    CJ[Closing job] --> EN[Endings]
    BS --> EN
    RL[Relay]
  end
  subgraph settlement-service
    IN[Order intake] --> SDB[(settlement)]
    W[Worker] --> SDB
  end
  BS --> DB[(auction database)]
  AS --> DB
  EN --> DB
  RL --> DB
  RL -->|signed order| IN
  LH <--> RD[[Redis]]
  W --> PV[Provider]
```

## Why two services and not one or five

Bids must be fast and are many. Payments are slow, few, and talk to a company outside. They fail in different ways and need different rights: only the settlement service would hold the provider's password. That is a good border.

Bidding, endings and the live view stay together. Bids and endings use the same row and the same rules; a border between them would need a distributed agreement about the end. The live view would be the next part to become a service of its own, once
viewers need many more nodes than bids do.
