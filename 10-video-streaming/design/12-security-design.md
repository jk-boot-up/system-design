# 12 Security design
| Threat | Control | Residual risk |
|---|---|---|
| Others modifying or deleting your videos | HMAC bearer token; ownership checked on every owner call | identity is a stand-in (dev token behind a flag) |
| Path traversal / reading arbitrary blobs through playback | whitelisted file-name regex; blob keys built from the id + whitelisted parts only | – |
| Oversized or hostile uploads | streamed with a 500 MB limit enforced during the stream; `video/*` content type; ffprobe validates; ffmpeg runs without network and on a bounded duration/size | ffmpeg parser bugs: run workers unprivileged in their own pool, keep ffmpeg current |
| Hotlinking and unpublished videos | playback needs a READY video and its random UUID; ids are unguessable | **no signed, expiring URLs, DRM or virus scanning** (open) |
| Edge cache poisoning | the edge caches only 200s for whitelisted paths of READY videos | – |
| Denial of service by many uploads | per-user quotas and rate limits not built (open; use project 02 at the edge) | – |
