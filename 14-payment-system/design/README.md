# Payment system: design documents

Start with the [animation](walkthrough/index.html) for the idea, the [specification](SPEC.md) for the rules, and the [interview guide](16-interview-guide.md) to practise.

| Document | It answers |
|---|---|
| [SPEC](SPEC.md) | What must always be true, and what is out of scope |
| [01 High-level design](01-high-level-design.md) | The parts, and why each one exists |
| [02 Data flow](02-data-flow-diagrams.md) | Where card data, money facts and secrets travel |
| [03 Deployment](03-deployment.md) | One computer, and a cluster |
| [04 Database](04-database-design.md) | Tables, constraints, locks, balances |
| [05 Sequences](05-sequence-diagrams.md) | A payment, a lost answer, a race, a crash |
| [06 Flows](06-flow-diagrams.md) | Decisions: idempotency, recovery, reconciliation |
| [07 States](07-state-diagrams.md) | A payment, an operation, a break |
| [08 Classes](08-class-diagrams.md) | How the code is cut |
| [09 API](09-api-catalogue.md) · [10 Events](10-event-catalogue.md) | Addresses, codes, messages |
| [11 System, module and service diagrams](11-system-module-service-diagrams.md) | The same system at three distances |
| [12 Security](12-security-design.md) | Card numbers, keys, signatures, threats |
| [13 Observability](13-observability-and-slos.md) · [15 Runbooks](15-runbooks.md) | How we notice, and what we do then |
| [14 Capacity and performance](14-capacity-and-performance.md) | The estimate, the measured numbers, 10 times and 100 times more |
| [16 Interview guide](16-interview-guide.md) | A 45-minute plan, questions with answers |
| [Decision records](adr/README.md) | Why this and not that |
