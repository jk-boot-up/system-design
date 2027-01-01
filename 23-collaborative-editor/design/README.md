# Design documents

Start with the [specification](SPEC.md) or with the [animation](walkthrough/index.html).

| Document | Answers |
|---|---|
| [01 High-level design](01-high-level-design.md) | What are the parts, and how does an edit travel? |
| [02 Data flows](02-data-flow-diagrams.md) | Which data goes where, and what may be lost? |
| [03 Deployment](03-deployment.md) | How does it run here and in a cluster? |
| [04 Data design](04-database-design.md) | What is stored, and why does the lock matter? |
| [05 Sequences](05-sequence-diagrams.md) | Who says what to whom, also when something breaks? |
| [06 Flows](06-flow-diagrams.md) | How does the algorithm decide? |
| [07 States](07-state-diagrams.md) | Which states can a connection, an edit, a letter be in? |
| [08 Classes](08-class-diagrams.md) | How is the code cut? |
| [09 Interfaces](09-api-catalogue.md) | HTTP and WebSocket in detail |
| [10 Events](10-event-catalogue.md) | What is kept, what may be lost |
| [11 System and modules](11-system-module-service-diagrams.md) | What may know about what? |
| [12 Security](12-security-design.md) | Who may do what, and what can go wrong? |
| [13 Observing](13-observability-and-slos.md) | How do we notice that something is wrong? |
| [14 Capacity](14-capacity-and-performance.md) | How far does it go, and what then? |
| [15 Runbooks](15-runbooks.md) | What to do at three in the morning |
| [16 Interview guide](16-interview-guide.md) | How to tell all this in 45 minutes |
| [Decision records](adr/README.md) | Why this and not that |
