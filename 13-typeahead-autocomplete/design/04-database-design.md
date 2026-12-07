# 04 Database design
| Table | Columns | Notes |
|---|---|---|
| `query_counts` | `query` PK (normalised text), `score` (decayed as of `updated_at`), `total` (raw count), `updated_at` | one row per distinct query |
| `blocked_terms` | `term` PK, `added_by`, `created_at` | whole-word or phrase match |

Upsert: `score = score × 0.5^(max(0, Δt) / halfLife) + n`. `max(0, …)` keeps clock skew between nodes from inflating scores. Effective score at build time is `score × 0.5^((now − updated_at) / halfLife)`: the same function, so storing the pair (score, time) is enough to know the popularity at any later moment without rewriting rows.
Why decay in the row and not a rolling window of per-day counts: one row per query instead of one per query per day, constant update cost, and no job to expire old buckets. Trade-off: the shape of history is lost (a burst and a steady stream with the same decayed value look the same).
`query_counts_updated` supports operations that look at recent changes. Growth: ~100 B per row; 100 M queries ≈ 10 GB; rows below a tiny score could be deleted by a periodic clean-up (open).
