# Data flow diagrams

## The whole system
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--the-whole-system.dark.svg">
  <img alt="The whole system diagram" src="diagrams/data-flow-diagrams--the-whole-system.light.svg">
</picture>

Data flows from the database to the node in advance, never because of a call. The clock is an input like any other, and is not trusted.

## Which data is where
| Data | Place | If it is lost |
|---|---|---|
| Last tick | Memory of the node | Not needed: the successor starts at the end of the window |
| End of the window | Database, copied into memory | The database copy must not be lost; see [decision 0004](adr/0004-postgresql-keeps-the-leases.md) |
| Rest of a range, spare range | Memory of the node | A gap in the series |
| Next value of a series | Database | Duplicates; so it is backed up, and after a restore set forward by hand ([runbook](15-runbooks.md)) |
| Key of the public codes | Secret of the platform | Old codes cannot be read any more |
| Identifiers given out | Nowhere | Nothing: nobody has to remember them |

## From an identifier back to its parts
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--from-an-identifier-back-to-its-parts.dark.svg">
  <img alt="From an identifier back to its parts diagram" src="diagrams/data-flow-diagrams--from-an-identifier-back-to-its-parts.light.svg">
</picture>
