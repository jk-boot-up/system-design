# 09 API catalogue
Auth: bearer token. Errors: RFC 9457 with `code`. Ids are strings.
| Method | Path | Result |
|---|---|---|
| POST | `/api/v1/dev/token` | development only |
| POST | `/api/v1/posts` `{body}` | 201 `{id, author, body, createdAt}` · 400 `EMPTY_POST` `POST_TOO_LONG` |
| DELETE | `/api/v1/posts/{id}` | 204 · 404 (not yours or missing) |
| GET | `/api/v1/feed?limit≤100&cursor` | `{posts[], nextCursor|null}` · 400 `INVALID_LIMIT` `INVALID_CURSOR` |
| GET | `/api/v1/users/{id}/posts?limit&cursor` | same shape |
| GET | `/api/v1/users/{id}` | `{followers, following, celebrity}` |
| POST | `/api/v1/follows` `{followee}` | 204 · 400 `CANNOT_FOLLOW_SELF` · 409 `FOLLOW_LIMIT` |
| DELETE | `/api/v1/follows/{followee}` | 204 |
