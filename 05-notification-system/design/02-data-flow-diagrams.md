# 02 Data flow diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams.light.svg">
</picture>
| Table | Content | Notes |
|---|---|---|
| `preferences` | address per channel, channel switches, quiet hours + zone, opted-out templates | personal data |
| `templates` | `(name, channel)` → subject, body with `{{param}}` | HTML-escaped for email |
| `notifications` | the request: user, template, params, priority, `idempotency_key` UNIQUE, `request_hash` | the replay check compares the hash |
| `deliveries` | one row per (notification, channel): status, attempts, `next_attempt_at`, lease, provider, message id | **this table is the queue** (outbox); partial index on due rows |
Rendered bodies are stored on the delivery, so a retry sends exactly what was decided at accept time even if the template changes.
