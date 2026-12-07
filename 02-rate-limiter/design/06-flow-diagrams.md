# 06 Flow diagrams
**Token bucket (inside the Lua script)**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams.light.svg">
</picture>
**Sliding-window counter**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams-2.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams-2.light.svg">
</picture>
**Choosing the outcome of a failed store call**: rule failure policy OPEN → local limiter → `fallback_allowed | fallback_denied`; CLOSED → 503 `refused`.
