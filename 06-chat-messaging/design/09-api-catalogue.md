# 09 API catalogue
Auth: `Authorization: Bearer <token>`. Errors: RFC 9457 with `code`. WebSocket protocol: see SPEC §2.
| Method | Path | Result |
|---|---|---|
| POST | `/api/v1/dev/token` `{userId}` | development only (`chat.dev-tokens`), else 404 |
| POST | `/api/v1/conversations` `{kind DIRECT|GROUP, title?, members[]}` | 201 new · 200 existing DIRECT · 400 `INVALID_KIND` `INVALID_MEMBERS` `INVALID_MEMBER` |
| GET | `/api/v1/conversations` | `[{id, kind, title, lastSeq, lastReadSeq, unread}]` |
| GET | `/api/v1/conversations/{id}/messages?afterSeq&limit≤500` | `{messages[]}` oldest first · 403 `NOT_A_MEMBER` · 404 |
| POST | `/api/v1/conversations/{id}/messages` `{clientMsgId, body}` | 201 · 200 duplicate · 400 `INVALID_CLIENT_MSG_ID` `EMPTY_MESSAGE` `MESSAGE_TOO_LONG` · 403 |
| POST | `/api/v1/conversations/{id}/read` `{seq}` | `{readSeq}` (cursor never moves back) |
| GET | `/api/v1/presence?userIds=a,b` (≤100) | `{a: true, b: false}` |
| GET (ws) | `/ws?token=` | 401 on a bad token |
