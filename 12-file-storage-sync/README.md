# Dropbox / Google Drive

File storage and sync across devices: files are cut into content-defined chunks, stored once by their SHA-256, assembled into versions, and
kept in step between devices through a change journal. Edits upload only the chunks that changed; two edits of the same version never lose data
(the second becomes a conflicted copy); identical bytes are stored once across users, without letting anyone read what they never held.
Java 25, Spring Boot 4.2, PostgreSQL 19, S3-compatible object storage (SeaweedFS locally).

| Read | |
|---|---|
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) | Done/open, tools |
| [Specification](design/SPEC.md) · [Design documents](design/README.md) | Requirements, protocol, flows, ADRs |

```
12-file-storage-sync/
├─ design/
├─ services/sync-service/    chunk store, versions, change journal, conflicts, GC; includes the reference chunker (core/Chunker)
├─ deploy/compose            PostgreSQL, SeaweedFS (S3), two sync nodes (project "filesync")
├─ deploy/k8s                Deployment, HPA, PDB, network policy, overlays
└─ tests/e2e/SyncSmoke.java  a reference client: two devices on two nodes, delta upload, conflict, rename, cross-user dedup
```
Ports 20200–20299: PostgreSQL 20232, S3 20233, nodes 20281 and 20282.
