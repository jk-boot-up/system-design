# Distributed cache: design documents
Start with the [animated walkthrough](walkthrough/index.html) or the [specification](SPEC.md).

| Document | What it answers |
|---|---|
| [SPEC](SPEC.md) | What the system does, what it promises, and what it does not |
| [01 High-level design](01-high-level-design.md) | The parts and why they are cut this way |
| [02 Data flow](02-data-flow-diagrams.md) | Which data goes where |
| [03 Deployment](03-deployment.md) | Compose here, Kubernetes elsewhere |
| [04 Data design](04-database-design.md) | Tables, entries in memory, versions |
| [05 Sequences](05-sequence-diagrams.md) | Miss, race, death, join |
| [06 Flows](06-flow-diagrams.md) | Decisions step by step |
| [07 States](07-state-diagrams.md) | Entry, key, node, breaker |
| [08 Classes](08-class-diagrams.md) | How the code is cut |
| [09 Interfaces](09-api-catalogue.md) | HTTP, commands, library |
| [10 Messages](10-event-catalogue.md) | What travels between nodes |
| [11 System and modules](11-system-module-service-diagrams.md) | Who may depend on whom |
| [12 Security](12-security-design.md) | Threats, defences, gaps |
| [13 Observability](13-observability-and-slos.md) | Goals, metrics, alerts |
| [14 Capacity and performance](14-capacity-and-performance.md) | The arithmetic and the measured numbers |
| [15 Runbooks](15-runbooks.md) | What to do at three in the morning |
| [16 Interview guide](16-interview-guide.md) | How to tell all this in 45 minutes |
| [Decision records](adr/README.md) | Ten times "why this and not that" |
