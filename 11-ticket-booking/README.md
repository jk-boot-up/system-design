# Ticket booking

Seat selling under contention: a seat is held for a few minutes, paid for, then sold; many buyers racing for the same seat produce exactly one
winner and never a double sale. A Redis waiting room turns a flash-sale stampede into a steady admission rate.
Java 25, Spring Boot 4.2, PostgreSQL 19, Redis 8.

| Read | |
|---|---|
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) | Done/open, tools |
| [Specification](design/SPEC.md) · [Design documents](design/README.md) | Requirements, state machine, flows, ADRs |

```
11-ticket-booking/
├─ design/
├─ services/booking-service/   events, seats, holds, payment, bookings, waiting room; stateless nodes
├─ deploy/compose              PostgreSQL, Redis, two booking nodes (project "tickets")
├─ deploy/k8s                  Deployment, HPA, PDB, network policy, overlays
└─ tests/e2e/smoke.sh          20 buyers race for one seat across two nodes; flash sale through the waiting room
```
Ports 20100–20199: PostgreSQL 20132, Redis 20179, nodes 20181 and 20182.
