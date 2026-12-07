# 07 State diagrams
**A seat**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--state-diagrams.dark.svg">
  <img alt="State diagrams diagram" src="diagrams/state-diagrams--state-diagrams.light.svg">
</picture>
**A hold**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--state-diagrams-2.dark.svg">
  <img alt="State diagrams diagram" src="diagrams/state-diagrams--state-diagrams-2.light.svg">
</picture>
**A buyer in the waiting room**: `NoTicket` → `Waiting(ticket n)` → `Admitted(pass, 10 min)` → pass expires → `NoTicket`.
