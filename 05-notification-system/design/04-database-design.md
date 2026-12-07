# 04 Data design
See `V1__notifications.sql`. `preferences(user_id pk, addresses, channel switches, quiet_start/end/time_zone, opted_out text[])` · `templates(name, channel pk; subject, body)` · `notifications(id, user_id, template, params jsonb, priority, idempotency_key UNIQUE, request_hash)` · `deliveries(id, notification_id, channel UNIQUE per notification, status, attempts, next_attempt_at, locked_until, provider, …)`.
Indexes: partial `deliveries(next_attempt_at) WHERE status IN ('PENDING','SENDING')` (the queue), `deliveries(user_id, channel, created_at)` (rate limit, history).
Statuses: `PENDING → SENDING → SENT | PENDING (retry) | DEAD | FAILED`; `SUPPRESSED` is created terminal.
Retention (open): partition `deliveries` by month, drop partitions after 30–90 days; delete `preferences` on account deletion.
