# 09 API catalogue
Errors are RFC 9457 problem documents with a stable `code`.

## paste-service (`:19280`)
| Method | Path | Result |
|---|---|---|
| POST | `/api/v1/pastes` `{content, language?, expiresInSeconds?}` | 201 `{id, url, language, createdAt, expiresAt, sizeBytes, deleteToken}` · 400 `EMPTY_CONTENT` `INVALID_LANGUAGE` `INVALID_EXPIRY` `INVALID_REQUEST` · 413 `CONTENT_TOO_LARGE` (512 KiB) · 503 `STORE_UNAVAILABLE` |
| GET | `/api/v1/pastes/{id}` | 200 with content · 404 `PASTE_NOT_FOUND` (never existed, expired or deleted) |
| GET | `/api/v1/pastes/{id}/raw` | `text/plain`, `nosniff`, `Content-Security-Policy: sandbox`, cacheable 30 s |
| DELETE | `/api/v1/pastes/{id}` `Authorization: Bearer <deleteToken>` | 204 · 401 · 403 `TOKEN_INVALID` · 404 |
Expiry: 60 s to 365 days, default 7 days.

## kv-node client API (`:19201`…)
| Method | Path | Result |
|---|---|---|
| PUT | `/api/v1/kv/{key}` `{value, context?, ttlSeconds?}` | 200 `{key, context, replicaAcks, hintedAcks}` · 400 · 413 · 503 `QUORUM_NOT_REACHED` + `Retry-After` |
| GET | `/api/v1/kv/{key}` | 200 `{key, versions:[{value, writtenAtMs}], context, conflict}` · 404 · 503 |
| DELETE | `/api/v1/kv/{key}?context=` | 204 · 503 |
`context` is opaque: pass back what GET returned. `conflict: true` means several concurrent versions; merge them and PUT with the returned context.

## kv-node internal API (nodes only; `X-Internal-Token`)
`GET|PUT /internal/v1/kv/{key}` (a replica's versions), `POST /internal/v1/hints` (hold a write for a down node). 403 without the token.
