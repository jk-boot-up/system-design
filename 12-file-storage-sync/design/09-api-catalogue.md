# 09 API catalogue (`/api/v1`)
Errors are RFC 9457 problem JSON with `code`; bearer token on everything except `dev/token`.
| Method and path | Result |
|---|---|
| `POST /chunks/missing` `{hashes:[…≤5000]}` | `{missing:[…]}`: hashes the user has not uploaded |
| `PUT /chunks/{hash}` raw bytes (1 B – 8 MiB) | 204; 400 `HASH_MISMATCH`/`INVALID_HASH`; 413 `BAD_CHUNK_SIZE` |
| `GET /chunks/{hash}` | the bytes (immutable, cacheable); 404 if the user never uploaded it |
| `POST /files/commit` `{path, baseVersion?, deviceId, chunks:[{hash,size}]}` | 201 `{path, version, conflict:false}`; **200** `unchanged:true`; **202** `conflict:true` with the new `path`; 422 `MISSING_CHUNKS {missing}`; 404 `FILE_NOT_FOUND` (base given, no such file); 400 `INVALID_PATH`/`INVALID_DEVICE`; 413 `TOO_LARGE` |
| `POST /files/delete` `{path, baseVersion, deviceId}` | 201 tombstone version; 200 if already deleted; 409 `VERSION_CONFLICT {currentVersion}` |
| `POST /files/move` `{from, to, baseVersion, deviceId}` | 201 at the new path; 409 `TARGET_EXISTS`/`VERSION_CONFLICT` |
| `POST /files/restore` `{path, version, deviceId}` | 201 new version with the old content; 404 `VERSION_NOT_FOUND` |
| `GET /files/meta?path=&version?` | `{path, version, size, manifestHash, chunks:[{hash,size}], device, createdAt}` |
| `GET /files/versions?path=` | versions, newest first |
| `GET /files?prefix=` | current (not deleted) files under the prefix, ≤ 1000 |
| `GET /changes?cursor=0&limit=100&wait=0` | `{changes:[{seq,path,version,deleted,size,at}], nextCursor, hasMore}`; `wait` ≤ 30 s long-polls |
| `GET /usage` | `{logicalBytes}` of the caller's current files |
| `GET /stats` | admin only: stored chunks, bytes, versions, files |
