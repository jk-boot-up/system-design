# 12 Security design
| Threat | Control | Residual risk |
|---|---|---|
| Leaking private queries through suggestions | minimum aged score 3, normalised text only, no identity stored | a query typed by three people qualifies: stronger k-anonymity (distinct users) and PII scrubbing (emails, card numbers) are open |
| Offensive suggestions | blocklist (admin only); blocked words remove any query containing them at the next rebuild | lists need maintenance; edge copies live ≤ ~90 s |
| Poisoning the ranking (bots) | per-user 30 searches/min, same query counts once per minute per user, token required | many accounts can still push a query: add reputation or per-IP limits at the edge (project 02) |
| Memory exhaustion | buffer capped at 100 000 distinct queries (503 beyond), query length ≤ 100 | – |
| Admin abuse | admin endpoints only for `admin-users`; tokens expire in 15 minutes | identity is a stand-in (dev tokens behind a flag) |
| Cache poisoning | the edge caches only `GET /suggest` responses; keys include the whole query | – |
| Injection | queries are data: never used to build SQL (parameters) or HTML (JSON out); clients must escape when rendering | – |
