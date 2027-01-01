# 08 Classes

## The outcome has one door

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-outcome-has-one-door.dark.svg">
  <img alt="The outcome has one door diagram" src="diagrams/class-diagrams--the-outcome-has-one-door.light.svg">
</picture>

## Packages

| Package | Holds | May know |
|---|---|---|
| `core` | Money, state machine, journals, reconciliation, signatures, pauses | Only the JDK |
| `provider` | The gateway and its HTTP form | `core` |
| `store` | All SQL | `core` |
| `service` | The order of steps and transactions | all of the above |
| `api` | HTTP, access, problem documents | `service`, `store`, `core` |

`ProviderGateway.Answer` is a sealed type: `Succeeded`, `Failed`, `Unknown`, `NeverSeen`. A `switch` over it does not compile when a case is missing, so nobody can forget the timeout.
