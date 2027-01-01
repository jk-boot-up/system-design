# Distributed lock service: design documents

Start with the [specification](SPEC.md), then watch the [animated walkthrough](walkthrough/index.html). For an interview, read the
[interview guide](16-interview-guide.md) and the [decision records](adr/README.md).

| Document | Question it answers |
|---|---|
| [SPEC](SPEC.md) | What does it do and promise? |
| [01 High-level design](01-high-level-design.md) | Which parts are there and why? |
| [02 Data flow](02-data-flow-diagrams.md) | What travels where? |
| [03 Deployment](03-deployment.md) | Where does it run, here and in production? |
| [04 Data design](04-database-design.md) | What is on disk, byte by byte? |
| [05 Sequences](05-sequence-diagrams.md) | Who says what to whom, in which order? |
| [06 Flows](06-flow-diagrams.md) | How are decisions made? |
| [07 States](07-state-diagrams.md) | Through which states do nodes, locks and sessions go? |
| [08 Classes](08-class-diagrams.md) | How is the code divided? |
| [09 API](09-api-catalogue.md) | Which requests are there? |
| [10 Events](10-event-catalogue.md) | What does a watcher see? |
| [11 System, modules, services](11-system-module-service-diagrams.md) | The map at three distances |
| [12 Security](12-security-design.md) | Who may do what, and how is that enforced? |
| [13 Observability](13-observability-and-slos.md) | How do we notice trouble? |
| [14 Capacity and performance](14-capacity-and-performance.md) | How much can it do, measured and calculated? |
| [15 Runbooks](15-runbooks.md) | What to do when it is in trouble? |
| [16 Interview guide](16-interview-guide.md) | How to present it in 45 minutes? |
| [Decision records](adr/README.md) | Why this and not that? |
