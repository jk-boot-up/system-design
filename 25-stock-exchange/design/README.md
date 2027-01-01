# Design of the stock exchange

Read in this order if you have an hour: specification, high-level design, the decision records, capacity, interview guide.

| Document | What it answers |
|---|---|
| [Specification](SPEC.md) | What exactly is promised? |
| [High-level design](01-high-level-design.md) | Which parts are there, and why these? |
| [Data flow](02-data-flow-diagrams.md) | Where does each byte go? |
| [Deployment](03-deployment.md) | What runs where, here and in production? |
| [Data on disk and in tables](04-database-design.md) | What is stored, and in which format? |
| [Sequences](05-sequence-diagrams.md) | Who talks to whom, and in which order? |
| [Flows](06-flow-diagrams.md) | How are decisions made? |
| [States](07-state-diagrams.md) | Which states do orders and nodes have? |
| [Classes](08-class-diagrams.md) | Where is it in the code? |
| [Interfaces](09-api-catalogue.md) | HTTP and the binary protocol |
| [Events](10-event-catalogue.md) | Every event and its fields |
| [System, modules, services](11-system-module-service-diagrams.md) | The parts from far to near |
| [Security](12-security-design.md) | Who could do harm, and what stops them? |
| [Observability](13-observability-and-slos.md) | How do we know that it is well? |
| [Capacity and performance](14-capacity-and-performance.md) | How much, how fast, what next? |
| [Runbooks](15-runbooks.md) | What to do when an alert fires |
| [Interview guide](16-interview-guide.md) | How to tell this in 45 minutes |
| [Decision records](adr/README.md) | Why this and not that? |
| [Animated walkthrough](walkthrough/index.html) | The system in motion, read aloud |
