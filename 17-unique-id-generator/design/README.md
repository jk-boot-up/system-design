# Unique identifier generator: design documents

Read in this order if you prepare for an interview: the specification, the high-level design, decision 0001, the capacity page, and then the interview guide.

| Document | What it answers |
|---|---|
| [Specification](SPEC.md) | What is promised and what is not |
| [01 High-level design](01-high-level-design.md) | The parts, and why the database is not on the hot path |
| [02 Data flow](02-data-flow-diagrams.md) | Where numbers come from and where they go |
| [03 Deployment](03-deployment.md) | Local stack, Kubernetes, rollout |
| [04 Database design](04-database-design.md) | Two tables, three statements; identifiers as primary keys |
| [05 Sequences](05-sequence-diagrams.md) | A call, a lease, a takeover, a range |
| [06 Flows](06-flow-diagrams.md) | The decision inside the generator |
| [07 States](07-state-diagrams.md) | A window's life |
| [08 Classes](08-class-diagrams.md) | The code |
| [09 API](09-api-catalogue.md) · [10 Events](10-event-catalogue.md) | The interface; why there are no events |
| [11 System diagrams](11-system-module-service-diagrams.md) | System, modules, service |
| [12 Security](12-security-design.md) | Guessing, volume, keys |
| [13 Observability](13-observability-and-slos.md) · [15 Runbooks](15-runbooks.md) | What to watch, what to do |
| [14 Capacity and performance](14-capacity-and-performance.md) | Arithmetic and measured numbers |
| [16 Interview guide](16-interview-guide.md) | Forty-five minutes, with answers |
| [Decision records](adr/README.md) | Why this and not that |
| [Animation](walkthrough/index.html) | The design in motion, read aloud |
