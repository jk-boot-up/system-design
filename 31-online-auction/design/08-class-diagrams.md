# 08 Class diagrams

## auction-service

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--auction-service.dark.svg">
  <img alt="auction-service diagram" src="diagrams/class-diagrams--auction-service.light.svg">
</picture>

| Package | Contains | May know |
|---|---|---|
| `core` | Rules, steps, guard, mailboxes. Plain Java without a framework | Nothing else |
| `live` | Hub and bus | `core` |
| `store` | All SQL, the database clock | `core` |
| `service` | Transactions and jobs | all of the above |
| `api` | HTTP, tokens, problem details | `service` |

The three interfaces are the places where tests put something else: a clock that can be moved, a settlement service that is down, a bus that loses messages.
