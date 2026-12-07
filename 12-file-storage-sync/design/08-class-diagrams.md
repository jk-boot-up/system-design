# 08 Class diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--class-diagrams.dark.svg">
  <img alt="Class diagrams diagram" src="diagrams/class-diagrams--class-diagrams.light.svg">
</picture>
`Chunker` also lives in the reference client (`tests/e2e/SyncSmoke.java` uses the same algorithm); clients may use any chunker because the server only verifies hashes, never boundaries. 6 unit tests (chunker, paths) and 10 integration tests (delta upload, dedup, proof of possession, conflicts, retry idempotency, delete vs edit, restore, journal, GC safety, version pruning).
