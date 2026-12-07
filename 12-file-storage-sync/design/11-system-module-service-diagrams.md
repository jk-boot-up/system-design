# 11 System, module and service diagrams

Names are the names in the code (`services/sync-service`) and in `deploy/compose/compose.yaml`.

## 11.1 System diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-diagram.dark.svg">
  <img alt="System diagram diagram" src="diagrams/system-module-service-diagrams--system-diagram.light.svg">
</picture>

Bytes live in object storage at a key derived from their hash; everything that changes lives in PostgreSQL. A rename or restore touches only metadata ([ADR 0006](adr/0006-manifest-in-row.md)). The reference client is `tests/e2e/SyncSmoke.java`.

## 11.2 Module diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--module-diagram.dark.svg">
  <img alt="Module diagram diagram" src="diagrams/system-module-service-diagrams--module-diagram.light.svg">
</picture>

The chunker is also used by the test client; its tests check coverage, size limits and that an insertion changes only nearby chunks ([ADR 0001](adr/0001-content-defined-chunking.md)).

## 11.3 Key flow: sync an edited file

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--key-flow-sync-an-edited-file.dark.svg">
  <img alt="Key flow: sync an edited file diagram" src="diagrams/system-module-service-diagrams--key-flow-sync-an-edited-file.light.svg">
</picture>

Commit takes the user's account lock, so the journal has no gaps and a late commit cannot be missed by a cursor ([ADR 0002](adr/0002-account-lock-journal.md)).
