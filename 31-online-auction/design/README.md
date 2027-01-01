# Online auction: design documents

Start with the [animated walkthrough](walkthrough/index.html), then read the [specification](SPEC.md) and the [high-level design](01-high-level-design.md).
Before an interview, read the [interview guide](16-interview-guide.md).

| Document | What it answers |
|---|---|
| [SPEC](SPEC.md) | What the system does, the exact bidding rules, what it does not do |
| [01 High-level design](01-high-level-design.md) | The parts and the few ideas that everything rests on |
| [02 Data flow](02-data-flow-diagrams.md) | Where data comes from, where it rests, what is secret |
| [03 Deployment](03-deployment.md) | Compose here, Kubernetes in production |
| [04 Database](04-database-design.md) | Tables, indexes, transactions, locks |
| [05 Sequences](05-sequence-diagrams.md) | Bid, batch, ending, hand-over, live view, step by step |
| [06 Flows](06-flow-diagrams.md) | The decisions inside a bid and inside an ending |
| [07 States](07-state-diagrams.md) | Auction, settlement, outbox entry |
| [08 Classes](08-class-diagrams.md) | The code and who may call whom |
| [09 API](09-api-catalogue.md) | Every endpoint with examples and errors |
| [10 Events](10-event-catalogue.md) | Outbox topics, live messages, stream events |
| [11 System, modules, services](11-system-module-service-diagrams.md) | The view from outside to inside |
| [12 Security](12-security-design.md) | Threats and answers |
| [13 Observability](13-observability-and-slos.md) | Metrics, objectives, alerts |
| [14 Capacity and performance](14-capacity-and-performance.md) | The arithmetic and the measured numbers |
| [15 Runbooks](15-runbooks.md) | What to do when something is wrong |
| [16 Interview guide](16-interview-guide.md) | A plan for 45 minutes, deep dives, follow-up questions |
| [Decision records](adr/README.md) | Why this and not that |
