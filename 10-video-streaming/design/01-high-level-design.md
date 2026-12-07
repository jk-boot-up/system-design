# 01 High-level design
**Components.** `video-service` (stateless; REST API, playback origin, and an in-process worker), PostgreSQL (videos table doubles as the job queue), object storage (`src/{id}` source, `hls/{id}/…` output), CDN edge (nginx `proxy_cache` in compose; a real CDN in production).
**Upload path.** create row (UPLOADING) → `PUT /videos/{id}/source` streams the body to the blob store with a size cap → row QUEUED.
**Encode path.** worker claims a row (`status IN QUEUED, PROCESSING with expired lease`, `SKIP LOCKED`), downloads the source to a temp dir, `ffprobe`s it, builds the ladder, runs `ffmpeg` per rendition (6 s segments, keyframes aligned), uploads each rendition, the poster, and last `master.m3u8`; sets READY.
**Play path.** player GETs `master.m3u8` → picks a rendition by bandwidth → fetches `index.m3u8` and `.ts` segments. Each goes player → edge → (miss) → origin node → object storage.
**Scaling.** API and workers scale with the Deployment (HPA on CPU); encoding is CPU-bound so worker count, not API count, decides throughput. Egress is carried by the CDN, not by the nodes.
**Consistency.** The row is the source of truth for state; blobs are written before the state change, so state READY implies files exist.
