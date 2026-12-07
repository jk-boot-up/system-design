# 12 Security design
| Threat | Control | Residual risk |
|---|---|---|
| Spam through the API (an attacker triggers notifications to a victim) | per-user, per-channel rate limit for NORMAL priority (20/hour); opt-out and quiet hours; callers are internal | a compromised internal caller can use CRITICAL, which bypasses limits: restrict who may send CRITICAL (open: per-caller quotas and authentication) |
| Injection through template parameters | email bodies are HTML-escaped; parameters are data, templates are fixed rows; a missing parameter rejects the request | SMS and push are plain text; a template author must not trust parameters in URLs |
| Replay and double sends | idempotency key + request hash; delivery id as provider idempotency key; lease-based claiming | provider without idempotency may duplicate after a worker crash (documented, ADR 0003) |
| Personal data at rest | addresses in `preferences`; rendered bodies in `deliveries` (may contain personal data) | retention is a deployment decision: purge or partition-drop `deliveries` after 30–90 days; encrypt the volume |
| Unauthorised API use | none in this repository: internal only behind mTLS + NetworkPolicy | add caller authentication and quotas before exposing anywhere |
| Provider credentials | secrets store, never in the image | – |
| Opt-out violations | `OPTED_OUT`, `CHANNEL_DISABLED` recorded as SUPPRESSED with the reason (an audit trail) | CRITICAL bypass is deliberate and limited to what the caller marks |
