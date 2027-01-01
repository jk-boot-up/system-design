# 09 Interfaces

## HTTP of the catalogue
| Request | Answer | Errors |
|---|---|---|
| `GET /api/v1/products/{id}` | 200, the product as JSON, header `X-Cache` | 400 bad id, 404 unknown, 503 with `Retry-After` when the database is at its limit |
| `PUT /api/v1/products/{id}` with `X-Api-Key` and `{"name":"…","priceCents":4200}` | 200 `{"id":42,"version":2}` | 400 bad body, 401 wrong key, 404 unknown |
| `GET /api/v1/products/{id}/location` | 200, key, epoch, owner and copy | 503 before the first map |
| `GET /api/v1/stats` | 200, counters of this process | |
| `GET /actuator/health/readiness`, `/liveness`, `/actuator/prometheus` | Health and metrics | |

`X-Cache` is one of: `NEAR` (this process), `HIT` (a node), `WAITED` (a node, after another caller loaded it), `SHARED` (joined a request on its way), `LOADED` (database, stored), `DIRECT` (database, because the cache could not help).

In demo mode `?protection=none|local|leased|full` switches the defences of one request. Outside of demo mode the parameter is refused. Errors are problem details (RFC 9457, a standard form for errors in JSON). `PUT` may be repeated: the same body again changes nothing and gives the same version.

```bash
curl -i http://127.0.0.1:20621/api/v1/products/42
curl -X PUT http://127.0.0.1:20621/api/v1/products/42 -H 'X-Api-Key: local-development-admin-key' \
     -H 'Content-Type: application/json' -d '{"name":"Lamp","priceCents":4200}'
```

## Commands of a node (Redis protocol, port 7000)
The connection must begin with `AUTH password`.

| Command | Answer | Note |
|---|---|---|
| `GET key` | value or nil | Owner only |
| `GETL key` | `HIT value ttl hot`, or `LEASE token`, or `WAIT` | The read that the library uses |
| `LEASE key` | token, or 0 | For an early refresh; the value stays |
| `SETL key token value ttl` | 1 stored, 0 refused | Refused when the lease ended by time or by a delete |
| `SET key value [PX ms]` | OK | Without a lease |
| `DEL key` | 1 or 0 | Only after the copy confirmed; otherwise `NOREPL` |
| `GETR key` | value or nil | The copy may answer too |
| `PTTL key` | ms, −1 without an end, −2 missing | |
| `CLUSTER MAP` | `epoch;id@host:port#incarnation,…` | Also from a node that does not serve |
| `CLUSTER OWNERS key` | owner, copy | |
| `HOTKEYS`, `INFO`, `DBSIZE`, `PING` | for people | |
| `REPL SET key value ttl version`, `REPL DEL key version` | 1 or 0 | Between nodes |
| `GOSSIP text` | text | Between nodes: `PING`, `PONG`, `PROPOSE`, `VOTE` |

| Error | Meaning | What the library does |
|---|---|---|
| `MOVED host:port epoch` | Another node owns this key | Fetches the map, asks again |
| `CLUSTERDOWN` | This node hears no majority, or is leaving | Reads from the copy, else from the database |
| `NOREPL` | Deleted on the owner, not confirmed by the copy | Reports it; the note stays |
| `TOOBIG`, `ERR` | The request is wrong | Reports a mistake of the program |
| `NOAUTH`, `WRONGPASS` | | Does not connect |

Look around with the official tool:
```bash
docker run --rm -it --network distributed-cache_default redis:8.4.8-alpine redis-cli -h cache-1 -p 7000 -a local-development-password CLUSTER MAP
```

## HTTP of a node (port 7100)
`/health/live`, `/health/ready` (503 when it does not serve), `/metrics`, `/cluster`.

## The library
```java
LoadingCache cache = new LoadingCache(new CacheClient(CacheClient.Settings.of(seeds, password)), LoadingCache.Settings.defaults());
LoadingCache.Result r = cache.get("product:v1:42", key -> loadFromDatabase(key), Protection.FULL);
cache.invalidate("product:v1:42");      // after the commit
```
A loader returns null for "does not exist"; that is cached for 30 seconds.
