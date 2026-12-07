# 12 Security design
| Threat | Control | Residual risk |
|---|---|---|
| Reading another user's data by knowing a chunk hash | proof of possession (N1): you can reference or read a chunk only if **you** uploaded those bytes (`owner_chunks`) | the price: bytes the server already has are still uploaded once per user (ADR 0003) |
| Corrupt or malicious chunks | the server re-hashes every upload and rejects mismatches; size limit 8 MiB per chunk, 20 000 chunks per file | – |
| Path tricks | paths normalised to Unicode NFC, absolute, no `..` or empty parts | – |
| Account takeover | HMAC bearer token; every query scoped to the token's user | identity is a stand-in (dev tokens behind a flag); admin endpoints limited by `adminUsers` |
| Data loss by races | conflicts never overwrite; account row lock orders commits; GC excluded from writers by an advisory lock | – |
| Storage cost abuse | `/usage` per user; no quotas or rate limits (open) | – |
| Confidentiality from the operator | none: chunks are stored in clear; **client-side encryption would break cross-user dedup** (open trade-off) | operators can read data |
| Sharing and ACLs | not built | – |
