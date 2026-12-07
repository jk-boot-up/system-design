# 02 Data flow diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams.light.svg">
</picture>
| Data | Where | Lifetime |
|---|---|---|
| `query_counts(query, score, updated_at)` | PostgreSQL | permanent; the decayed score is history and popularity in one row |
| `blocked_terms` | PostgreSQL | until unblocked |
| serving trie | each node's memory | rebuilt ≤ 30 s after a change; at most 10 min old |
| suggestion responses | edge / browser | 30 s + 60 s stale |
No user identity is stored with a query: only normalised text and a score.
