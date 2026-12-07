# 06 Flow diagrams
**Commit decision (SPEC §5)**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams.light.svg">
</picture>
**Content-defined chunking**: gear hash over a sliding window; cut where the hash matches a mask; minimum 256 KiB, average ≈ 1 MiB, maximum 4 MiB. After an insertion the cutter re-synchronises at the next old boundary, so later chunks are identical (a 100-byte insertion in 2 MB changes ≤ 4 chunks in the test; fixed blocks share ≤ 1).
**Delete and rename**: delete with a stale base → 409 (an edit wins); rename moves the manifest pointer, no data; a deleted path may be created again.
