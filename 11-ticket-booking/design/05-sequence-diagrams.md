# 05 Sequence diagrams
**Hold, then confirm**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--sequence-diagrams.dark.svg">
  <img alt="Sequence diagrams diagram" src="diagrams/sequence-diagrams--sequence-diagrams.light.svg">
</picture>
**Waiting room**: `POST` → ticket n (`INCR`); a node advances `admitted` by `admitPerSecond` each second (Lua); `GET` returns position; a buyer whose ticket ≤ admitted receives a pass (10 min); holding without a pass → 403 `NOT_ADMITTED`.
