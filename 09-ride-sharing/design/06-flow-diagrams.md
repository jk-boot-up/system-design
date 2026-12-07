# 06 Flow diagrams
**Nearest-driver search**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams.light.svg">
</picture>
**Surge**: `surge = clamp(1 + 0.5 × (open requests ÷ available drivers − 1), 1, 3)` per geohash-5 cell, demand over the last 5 minutes, rounded to 0.1. **Fare**: (250 + 120 × km + 30 × min) × surge cents, minimum 500; road km = straight line × 1.3 at 30 km/h.
**Location update**: validate coordinates → write hash with TTL → if the cell changed, remove from the old cell set and add to the new one → a driver with an active trip is never advertised as available, whatever the app sends.
