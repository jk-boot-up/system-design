# 11 System, module and service diagrams

Names are the names in the code (`services/booking-service`) and in `deploy/compose/compose.yaml`.

## 11.1 System diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-diagram.dark.svg">
  <img alt="System diagram diagram" src="diagrams/system-module-service-diagrams--system-diagram.light.svg">
</picture>

All contention sits on seat rows in PostgreSQL, so different seats never contend ([ADR 0001](adr/0001-seat-row-is-the-lock.md)). The waiting room limits how many buyers contend at once ([ADR 0004](adr/0004-redis-waiting-room.md)).

## 11.2 Module diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--module-diagram.dark.svg">
  <img alt="Module diagram diagram" src="diagrams/system-module-service-diagrams--module-diagram.light.svg">
</picture>

## 11.3 Hold and booking states

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--hold-and-booking-states.dark.svg">
  <img alt="Hold and booking states diagram" src="diagrams/system-module-service-diagrams--hold-and-booking-states.light.svg">
</picture>

Payment runs outside the database transaction, and a hold that is paying is protected for at least 30 s ([ADR 0003](adr/0003-payment-outside-transaction.md)).
