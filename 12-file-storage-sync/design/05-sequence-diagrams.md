# 05 Sequence diagrams
**Edit a file (delta upload and commit)**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--sequence-diagrams.dark.svg">
  <img alt="Sequence diagrams diagram" src="diagrams/sequence-diagrams--sequence-diagrams.light.svg">
</picture>
**Other device**: `GET /changes?cursor=17&wait=25` returns at once with changes 18… or waits up to 25 s → `GET /files/meta?path=` → downloads only chunks it lacks → reassembles.
**Garbage collection**: take the exclusive advisory lock (writers hold the shared one, so no commit is in flight) → select chunks with no version referencing them and idle > 1 h → delete rows → delete bytes.
