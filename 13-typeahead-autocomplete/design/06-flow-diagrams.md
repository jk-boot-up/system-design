# 06 Flow diagrams
**Lookup**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams.light.svg">
</picture>
**Ranking**: score halves every 7 days; ties: shorter query first, then alphabetical. **Search admission**: valid token → length ≤ 100 → user under 30/min → same text from the same user within 60 s counts once → buffer below 100 000 distinct queries (else 503) → counted. **Minimum score** 3.0 keeps one person's private query out of suggestions.
