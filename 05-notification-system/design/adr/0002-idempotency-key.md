# 0002 Idempotency-Key, required
**Accepted.** Callers retry on timeouts; without a key a retry sends a second email. The key is required, unique in the database (so concurrent duplicates race to one winner via `ON CONFLICT DO NOTHING`), and bound to a hash of the request so reuse with different content is rejected (422), not silently ignored.
