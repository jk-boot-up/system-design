# 07 State diagrams
**A WebSocket connection**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--state-diagrams.dark.svg">
  <img alt="State diagrams diagram" src="diagrams/state-diagrams--state-diagrams.light.svg">
</picture>
**Presence of a user**: online while at least one connection entry has an expiry in the future; a node crash leaves entries that expire in ≤ 40 s.
**Read state per member**: `last_read_seq` only increases; unread = `last_seq − last_read_seq`.
**A message**: has no mutable states in this version (no edit or delete): `Stored (seq n)` is final; delivery is a separate best-effort side effect.
