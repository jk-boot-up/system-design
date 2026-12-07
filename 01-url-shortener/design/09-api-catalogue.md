# 09 API catalogue

## Conventions
* JSON, UTF-8, times ISO-8601 UTC. Versioned path `/api/v1`.
* **Errors are RFC 9457 problem documents** (`application/problem+json`): `type`, `title`, `status`, `detail`, plus a stable
  machine-readable `code`. Clients switch on `code`, never on `detail`.
* `POST` is **idempotent** through the optional `Idempotency-Key` header (16–64 characters of `A-Za-z0-9_-`). A replay with the same
  key and target returns `200` with the original link (without the delete token); the same key with another target is `422`.
* No accounts: creating a link returns a **delete token** once. Only its SHA-256 is stored. Deleting needs `Authorization: Bearer <token>`.
* Unknown JSON properties are rejected (`INVALID_REQUEST`).

## url-service (`:19080`)

| Method | Path | Request → response | Status and codes |
|---|---|---|---|
| POST | `/api/v1/links` | `{"target","alias"?,"expiresAt"?,"redirectCode"?}` → `{"key","shortUrl","target","redirectCode","createdAt","expiresAt"?,"deleteToken"}` with `Location` and `Cache-Control: no-store` | 201 · 200 replay · 400 `INVALID_URL` `INVALID_ALIAS` `INVALID_REDIRECT_CODE` `INVALID_EXPIRY` `INVALID_IDEMPOTENCY_KEY` `INVALID_REQUEST` · 409 `ALIAS_TAKEN` · 422 `TARGET_REFUSED` `IDEMPOTENCY_KEY_REUSED` |
| GET | `/api/v1/links/{key}` | link metadata (no token) | 200 · 404 `LINK_NOT_FOUND` · 410 `LINK_GONE` |
| DELETE | `/api/v1/links/{key}` | `Authorization: Bearer <deleteToken>` | 204 (also when already deleted) · 401 `TOKEN_REQUIRED` · 403 `TOKEN_INVALID` · 404 |
| GET | `/actuator/health`, `/actuator/prometheus` | operations | 200 |

Rules: `redirectCode` is 301 or 302 (default 302). `expiresAt` must be in the future and at most 10 years ahead. A target must be
`http` or `https`, at most 2048 characters, without credentials, and not a private, loopback, link-local or own-service address.
Aliases are 3–32 characters of `A-Za-z0-9_-`, not reserved (`api`, `admin`, …), and a 7-character alias must contain `-` or `_`
(generated keys are 7 characters of `A-Za-z0-9`, so the two spaces never overlap; ADR 0006).

## redirect-service (`:19081`)

| Method | Path | Result |
|---|---|---|
| GET | `/{key}` | 301/302 with `Location` · 404 · 410 |

## click-analytics (`:19082`)

| Method | Path | Result |
|---|---|---|
| GET | `/api/v1/links/{key}/stats` | `{"total":n,"daily":[{"day","clicks"}]}` |

`days` (1–366, default 30) limits the daily list; `total` counts every day. A link with no recorded clicks answers zeros (this service does not know which links exist). Errors are problem+json (`LINK_NOT_FOUND`, `INVALID_DAYS`). Statistics belong to the service that owns click data, not to url-service.

Redirect responses: `302` is never cached by clients (every visit can be counted); `301` carries `Cache-Control: public, max-age=86400`;
`410` carries `max-age=300`; `404` is `no-store`. Every redirect has `Referrer-Policy: no-referrer`. Only `http` and `https`
targets are ever emitted.
