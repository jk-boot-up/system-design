# Design documents: metrics and monitoring

Start with the [animation](walkthrough/index.html), then read in this order:

| Document | Answers |
|---|---|
| [SPEC](SPEC.md) | What must it do, and what not? |
| [01 High-level design](01-high-level-design.md) | Which parts are there, and why these? |
| [02 Data flow](02-data-flow-diagrams.md) | Where does a sample go? |
| [03 Deployment](03-deployment.md) | How does it run here and in a cluster? |
| [04 Storage design](04-database-design.md) | What is on the disk, byte by byte? |
| [05 Sequences](05-sequence-diagrams.md) | Who calls whom, in which order? |
| [06 Flows](06-flow-diagrams.md) | How are decisions made? |
| [07 States](07-state-diagrams.md) | Which states do alerts, blocks and groups have? |
| [08 Classes](08-class-diagrams.md) | How is the code cut? |
| [09 API](09-api-catalogue.md) | Which requests are there? |
| [10 Messages](10-event-catalogue.md) | What do the services tell each other? |
| [11 Modules](11-system-module-service-diagrams.md) | What depends on what? |
| [12 Security](12-security-design.md) | What can go wrong on purpose? |
| [13 Observability](13-observability-and-slos.md) | Who watches the watcher? |
| [14 Capacity](14-capacity-and-performance.md) | How much, how fast, and what breaks at ten times? |
| [15 Runbooks](15-runbooks.md) | What do I do when it is broken? |
| [16 Interview guide](16-interview-guide.md) | How do I explain this in 45 minutes? |
| [Decisions](adr/README.md) | Why this and not that? |
