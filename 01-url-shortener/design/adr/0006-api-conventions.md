# 0006 API conventions: problem+json, idempotency key, delete token, disjoint alias space
**Status:** accepted.

* **Errors: RFC 9457 `application/problem+json`** with a stable `code`. It is the IETF standard, Spring supports it natively, and
  clients get one shape for every error. (Replaces the ad-hoc `{"error":…}` envelope in the first draft of the catalogue.)
* **Idempotency: `Idempotency-Key` header** on `POST`, stored as a unique column. Retrying a timed-out request must not create a
  second link. Same key with a different target is rejected rather than silently returning the wrong link.
* **Ownership without accounts: a random 256-bit delete token**, returned once, stored as SHA-256, compared in constant time.
  Chosen over HMAC-derived tokens because rotating a server secret would invalidate every issued token. Accounts and OAuth 2.0
  are a later extension; the token stays valid as a capability.
* **Alias space: a 7-character alias must contain `-` or `_`.** Generated keys never contain them, so custom and generated keys
  cannot collide and no cross-check against the generator is needed (supersedes the reverse-scramble check in SPEC §5, first draft).
* **Statistics live in click-analytics**, not url-service, to keep each service the owner of its data.
* **Time is injected (`Clock`)**; all timestamps are `timestamptz` in UTC.
