# 07 State diagrams
**A delivery**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--state-diagrams.dark.svg">
  <img alt="State diagrams diagram" src="diagrams/state-diagrams--state-diagrams.light.svg">
</picture>
**Idempotency of a request**: `Unseen → Stored (key, hash)`; a repeat with the same hash is a replay (200); a repeat with another hash is rejected (422); keys are never reused for other requests.
