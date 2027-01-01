# Design documents

Read the [specification](SPEC.md) and the [high-level design](01-high-level-design.md) first, then watch the [walkthrough](walkthrough/index.html): it shows the same system in motion, with a voice.
The [decision records](adr/README.md) say why each part is as it is, and the [interview guide](16-interview-guide.md) turns all of it into a 45-minute conversation.

| Document | What it answers |
|---|---|
| [Specification](SPEC.md) | What must it do, and how do we know that it does? |
| [High-level design](01-high-level-design.md) | Which parts are there, and what does each promise? |
| [Data flow](02-data-flow-diagrams.md) | Which data goes where? |
| [Deployment](03-deployment.md) | Where does it run, here and in production? |
| [Database design](04-database-design.md) | Tables, indexes, and the format of the volume files |
| [Sequences](05-sequence-diagrams.md) | Who talks to whom, in which order? |
| [Flows](06-flow-diagrams.md) | How is a read, a repair, a compaction decided? |
| [States](07-state-diagrams.md) | Life of a blob, a node, an upload |
| [Classes](08-class-diagrams.md) | How is the code cut? |
| [API](09-api-catalogue.md) and [events](10-event-catalogue.md) | What can a caller ask for? |
| [System, modules, services](11-system-module-service-diagrams.md) | The same system from three distances |
| [Security](12-security-design.md) | Who may do what, and what if somebody tries more? |
| [Observability and objectives](13-observability-and-slos.md) | How do we see that it is healthy? |
| [Capacity and performance](14-capacity-and-performance.md) | How far does it go, and what stops it? |
| [Runbooks](15-runbooks.md) | What to do when it is not healthy |
| [Interview guide](16-interview-guide.md) | How to tell all this in 45 minutes |
