# 09 API catalogue
Errors: RFC 9457 with stable `code`.
| Method | Path | Result |
|---|---|---|
| POST | `/api/v1/notifications` header `Idempotency-Key` (8–128), `{userId, template, params{}, priority?=NORMAL, channels?[]}` | 202 new · 200 replay (`replayed:true`) · 400 `INVALID_IDEMPOTENCY_KEY` `INVALID_USER` `INVALID_PARAMS` `INVALID_PRIORITY` `INVALID_CHANNEL` `MISSING_PARAM` `NO_MATCHING_CHANNEL` · 404 `UNKNOWN_TEMPLATE` · 422 `IDEMPOTENCY_KEY_REUSED` |
| GET | `/api/v1/notifications/{id}` | notification with deliveries `{channel,status,reason,attempts,provider,nextAttemptAt,sentAt}` |
| GET | `/api/v1/deliveries?status=DEAD&limit=` | operator list |
| POST | `/api/v1/deliveries/{id}/retry` | 202 (DEAD/FAILED only) · 409 `NOT_RETRYABLE` |
| GET/PUT | `/api/v1/users/{id}/preferences` | `{email, phone, pushToken, emailEnabled, smsEnabled, pushEnabled, quietStart "HH:mm", quietEnd, timeZone, optedOut[]}` · 400 `INVALID_QUIET_HOURS` `INVALID_PREFERENCES` |
