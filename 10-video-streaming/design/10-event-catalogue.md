# 10 Event and message catalogue
No broker: the `videos` row is the job (queue in PostgreSQL, ADR 0002).
| Message | Medium | Notes |
|---|---|---|
| Transcode job | `videos` row with status QUEUED | claimed with `SKIP LOCKED`; lease 30 min; `attempts` ≤ 3 |
| Status change | row update | owners poll `GET /videos/{id}` |
| Output | blobs under `hls/{id}/` | immutable once READY |
| Open item: events | `VideoUploaded`, `VideoReady`, `VideoFailed` to a topic | would drive notifications (project 05: "your video is ready"), thumbnails, moderation, search indexing |
