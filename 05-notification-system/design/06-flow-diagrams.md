# 06 Flow diagrams
**What happens to one channel of a notification (at accept time)**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams.light.svg">
</picture>
**Handling one claimed delivery**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams-2.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams-2.light.svg">
</picture>
`CRITICAL` skips the opt-out, switch, rate and quiet-hour checks (password resets must arrive) but still needs an address.
