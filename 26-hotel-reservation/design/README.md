# Design documents

Start with the [specification](SPEC.md) and the [animation](walkthrough/index.html); read the [decision records](adr/README.md) for the reasons.

| Document | What is in it |
|---|---|
| [SPEC](SPEC.md) | The problem, the rules that must always hold, goals |
| [01 High-level design](01-high-level-design.md) | Parts, the way of a request, what happens when a part fails |
| [02 Data flow](02-data-flow-diagrams.md) | Where data comes from and where it stays |
| [03 Deployment](03-deployment.md) | One computer, and a cluster |
| [04 Database](04-database-design.md) | Tables, indexes, locks, growth |
| [05 Sequences](05-sequence-diagrams.md) | Hold, pay, lost answer, search |
| [06 Flows](06-flow-diagrams.md) | Decisions inside a hold, a confirmation and the reconciler |
| [07 States](07-state-diagrams.md) | Reservation, refund, cache entry |
| [08 Classes](08-class-diagrams.md) | The code by package |
| [09 API](09-api-catalogue.md) | Every endpoint, code and header |
| [10 Events](10-event-catalogue.md) | The stream and its events |
| [11 System, modules, services](11-system-module-service-diagrams.md) | Who may call whom |
| [12 Security](12-security-design.md) | Threats and answers |
| [13 Observability](13-observability-and-slos.md) | Metrics, alerts, goals |
| [14 Capacity and performance](14-capacity-and-performance.md) | Arithmetic and measured numbers |
| [15 Runbooks](15-runbooks.md) | What to do when an alert comes |
| [16 Interview guide](16-interview-guide.md) | A 45-minute plan, questions and answers |
