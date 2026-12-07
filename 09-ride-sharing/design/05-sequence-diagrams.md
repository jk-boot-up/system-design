# 05 Sequence diagrams
**Request, offer, accept**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--sequence-diagrams.dark.svg">
  <img alt="Sequence diagrams diagram" src="diagrams/sequence-diagrams--sequence-diagrams.light.svg">
</picture>
**Offer expires or is declined**: the sweeper (every second) or the decline call returns the trip to SEARCHING with the driver added to its tried list and offers the next nearest; none left → `NO_DRIVERS`.
