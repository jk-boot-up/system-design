# 12 Security design
| Threat | Control | Residual risk |
|---|---|---|
| Direct access to the store or replica API | `/internal/v1/*` needs `KV_INTERNAL_TOKEN`; NetworkPolicy limits callers to kv pods and paste-service; the client API is not exposed outside | the default token must be replaced (it is named `change-me-in-production`): a deploy check should refuse to start with it (open) |
| Guessing paste ids | 12 Base62 characters from a secure random source (≈ 71 bits) | enumeration at scale needs edge rate limiting (project 02) |
| Deleting someone else's paste | one-time delete token, only its SHA-256 stored | a lost token cannot be recovered |
| Stored XSS through pastes | raw text served as `text/plain` with `nosniff` and `Content-Security-Policy: sandbox`; JSON responses escape content; no HTML rendering | a front end must also escape |
| Oversized bodies / memory exhaustion | `BodySizeFilter` caps pastes at 512 KiB; memory-only store makes capacity a security matter too | expiry is mandatory (default 7 days) |
| Secrets, tokens, PII in pastes | none stored specially; abuse reporting and scanning are out of scope | users may paste secrets: retention is short by default |
| Tampering in transit between nodes | token over cluster-internal HTTP; enable mTLS in the mesh for production | plain HTTP inside the cluster by default |
