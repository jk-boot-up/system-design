# Interfaces

## HTTP

Every call but the two marked ones needs `Authorization: Bearer <token>`. Errors are problem details (RFC 9457) with a stable `code`.

| Method and path | Purpose | Answers |
|---|---|---|
| `POST /api/v1/dev/token` (no token) | A token for any name; only when `EDITOR_DEV_TOKENS=true` | 200, 404 when switched off |
| `GET /api/v1/servers` (no token) | Addresses of the servers when there is no load balancer | 200 |
| `POST /api/v1/documents` | New document, optionally with text. Needs `Idempotency-Key` | 201; 200 with the same document for a key that was used before; 400, 422 |
| `GET /api/v1/documents` | My documents, at most 100, newest change first | 200 |
| `GET /api/v1/documents/{id}` | Title, owner, head number | 200, 404 |
| `GET /api/v1/documents/{id}/text` | The text as it is stored now; `ETag` is the head number | 200, 404 |
| `GET /api/v1/documents/{id}/statistics` | Letters, tombstones, runs, bytes of a snapshot | 200, 404 |
| `PUT /api/v1/documents/{id}/members/{user}` | `{"role":"editor"}` or `"viewer"`; owner only | 204, 403, 404, 409, 422 |
| `DELETE /api/v1/documents/{id}/members/{user}` | Takes the access away, also from open editors | 204, 403, 404, 409 |
| `DELETE /api/v1/documents/{id}` | Deletes the document; owner only | 204, 403, 404 |
| `GET /actuator/health/readiness`, `/actuator/prometheus` | For the platform | 200, 503 |

Who has no access gets 404 and not 403: the answer must not say whether a document exists.

## WebSocket `/ws`

Messages are JSON. The first one must be `hello`, within five seconds.

### From the editor

| Message | Meaning |
|---|---|
| `{"type":"hello","token":…,"doc":…,"seq":812,"site":4}` | Who I am, what I want, what I have read. `seq` 0: nothing. `site` 0: I need one |
| `{"type":"update","site":4,"ops":[…]}` | Consecutive edits of one site |
| `{"type":"presence","anchor":[4,17],"head":[4,20]}` | Selection, by the letters to the left of its two ends; `[0,0]` is the start of the text |
| `{"type":"ping"}` | Every 15 seconds; the server closes a connection that is silent for 60 |

An edit is an array, because one is sent for almost every key press:

```text
insert   [side, counter, parent site, parent counter, "text"]      side 0 = left child, 1 = right child
delete   [2, counter, site, start, length, site, start, length, …]
```

An insert uses up one counter for each letter (a unit of UTF-16, as in Java and JavaScript), a delete exactly one.

### From the server

| Message | Meaning |
|---|---|
| `{"type":"welcome","you":…,"role":…,"site":4,"seq":812, "snapshot":… or "items":[…],"present":[…]}` | The document or what was missed, and who is here |
| `{"type":"updates","items":[{"seq":813,"site":2,"ops":[…]}]}` | New updates, without a gap |
| the same with `{"seq":813,"site":4,"next":18}` | A receipt: this was yours, everything below counter 18 is stored |
| `{"type":"stored","site":4,"next":18}` | You sent something that is stored already |
| `{"type":"retry","afterMs":1000}` | It could not be stored now; send it again |
| `{"type":"presence","changed":[…],"gone":[…]}` | At most every 100 ms |
| `{"type":"role","role":"viewer"}` | Your role changed |
| `{"type":"error","code":…,"detail":…}` | An update was refused for good |

Codes of `error`: `read-only`, `not-your-site`, `counter-gap`, `unknown-character`, `malformed-text`, `update-too-large`, `document-too-large`.

### A full server

With `EDITOR_MAX_CONNECTIONS` open connections a server answers the handshake with 503. The client takes the next address.

### Closing codes

| Code | Reason | The client |
|---|---|---|
| 1012, 1013 | Server stops; document cannot be opened now | comes back, to another server |
| 4008 | Too slow in reading | comes back |
| 4429 | Too many messages: more than 40 a second for longer than a burst of 200 | comes back, slower |
| 4400, 4401, 4403, 4404 | Bad message, no valid token, no access, no such document | stays away |
