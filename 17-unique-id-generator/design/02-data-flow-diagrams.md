# Data flow diagrams

## The whole system
```mermaid
flowchart LR
  Caller[Calling service] -->|kind, count| API[HTTP layer]
  API -->|count| GEN[Generator<br/>last tick]
  CLK[Wall clock] -->|milliseconds| GEN
  WIN[Window<br/>worker, until] -->|limit| GEN
  GEN -->|identifiers as text| API
  API --> Caller
  KEEP[Lease keeper] -->|new end| WIN
  KEEP <-->|reserve, renew, give back| L[(worker_lease)]
  API -->|series, count| SEG[Range allocator<br/>current + spare]
  SEG <-->|next range| N[(number_series)]
```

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
```mermaid
flowchart LR
  ID["identifier<br/>64 bits"] -->|shift right by 22| T["41 bits: ms since 2026"]
  ID -->|shift right by 12, keep 10| W["worker"]
  ID -->|keep 12| S["sequence"]
  ID -->|eight keyed rounds| C["public code"]
  C -->|the same rounds backwards| ID
```
