# API catalogue

All bodies are JSON. Errors are problem details (RFC 9457, "Problem Details for HTTP APIs") with a stable `code`:

```json
{"type":"urn:problem:version-conflict","title":"Precondition Failed","status":412,"detail":"the place was changed since you read it; read it again","code":"version-conflict"}
```

## Places service

| Request | Who | Answer |
|---|---|---|
| `GET /api/v1/places/nearby?lat&lng&radius&category&limit&count` | anybody | `radius` 1 to 50000 m (1000), `limit` 1 to 50 (20). `count=true` also gives `matched`, the number of all places inside |
| `GET /api/v1/places/nearest?lat&lng&category&limit` | anybody | The nearest `limit` (10) within 50 km |
| `GET /api/v1/places/{id}` | anybody | One place, from the primary database |
| `POST /api/v1/places` | signed in | Header `Idempotency-Key` required. 201 when added, 200 when this key had already added it, 422 when the key was used for a different place |
| `PUT /api/v1/places/{id}` | owner | Header `If-Match` with the version seen. 412 when it is not the current one |
| `DELETE /api/v1/places/{id}` | owner | 204 |
| `GET /api/v1/index` | anybody | Name, size and age of this node's index |
| `GET /api/v1/compare?lat&lng&radius&category` | only with `PLACES_COMPARE` | The same question to three indexes and PostGIS, with the cells opened |
| `POST /api/v1/dev/token` | only with `PLACES_DEV_TOKENS` | A token for any name |

```bash
curl 'http://localhost:21200/api/v1/places/nearby?lat=48.2&lng=11.6&radius=500&limit=1&count=true'
```
```json
{"matched":782,"partial":false,"places":[{"place":{"id":105360,"name":"Maple Bridge grocery","category":"grocery","lat":48.1997689,"lng":11.5998773,"version":1},"distanceMetres":27}]}
```

- `partial: true`: the database does not answer and some names were not in the cache; the list is shorter than it should be.
- `matched` is null without `count=true`. Counting means checking every place in the circle, which in a dense city is hundreds of times the work ([decision 0003](adr/0003-stop-when-enough.md)).
- The answer has `Cache-Control: private, max-age=30`: the address holds a position, so shared caches must not keep it. Apps should round to 4 decimals (11 m) before they ask.
- A `PUT` that is sent again after a lost answer returns the changed place, not 412, as long as nobody changed it in between.

| Code | Status | Meaning |
|---|---|---|
| `invalid-request` | 400 | The `detail` says which value and what is allowed |
| `not-signed-in` | 401 | No token, or it is wrong or too old |
| `not-your-place` | 403 | |
| `place-not-found` | 404 | |
| `version-conflict` | 412 | Read again, show the difference, try again |
| `key-reused` | 422 | A programming error in the client |
| `version-required` | 428 | `If-Match` is missing |
| `store-unavailable` | 503 | With `Retry-After`. Send the same request again, with the same key |

## Friends service

All requests need a token. The person is always the one in the token; no request can name another "me".

| Request | Answer |
|---|---|
| `GET /api/v1/friends` | The people who agreed on both sides |
| `PUT /api/v1/friends/{user}` | `{"state":"asked"}` or `{"state":"friends"}`. The same answer whether the other person exists or not |
| `DELETE /api/v1/friends/{user}` | 204; ends it for both |
| `GET`, `PUT /api/v1/me/sharing` | `{"mode":"OFF"}`, `APPROXIMATE` or `EXACT`. 503 `hide-incomplete` when the old position could not be removed at once |
| `POST /api/v1/friends/nearby` with `{"lat","lng"}` | The friends within 5 km now. A POST, so that no position gets into an access log |

### WebSocket `/ws/friends`

The app speaks first:

```json
{"type":"hello","token":"…"}
{"type":"position","lat":48.2105,"lng":11.6005}
```

The node answers:

```json
{"type":"welcome","user":"mara","nearbyMetres":5000.0,"sharing":"APPROXIMATE"}
{"type":"friend","user":"ilo","near":true,"lat":48.2,"lng":11.6,"distanceMetres":1170,"approximate":false,"at":1798761600000}
{"type":"friend","user":"ilo","near":false}
{"type":"status","state":"interrupted"}
```

Each `friend` message replaces everything said about this friend before. Messages in between may be missing; the newest is always right.

| Close code | Meaning | What the app does |
|---|---|---|
| 1012 | The node stops | Connect again after a random time up to 10 s |
| 1013 | A store did not answer | Connect again, waiting longer each time |
| 4400 | Message not understood | A programming error: do not connect again |
| 4401 | No valid token within 5 s | Get a new token |
