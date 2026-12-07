# Video streaming: plan
1. Core: ladder (no upscaling, even dimensions), ffmpeg probe parsing, HLS master playlist, signed tokens. ✅
2. Storage: blob interface with filesystem and S3 implementations (streamed, size-limited). ✅
3. Job queue in PostgreSQL: `SKIP LOCKED` claim, lease, bounded retries, permanent failure for unplayable sources. ✅
4. API: create, upload, status, list, delete, playback origin with correct cache headers. ✅
5. Deploy: compose with an nginx edge cache, k8s with HPA, CI. ✅
6. Open: resumable multipart upload, DRM/signed playback URLs, per-title encoding, live streaming, thumbnails sprite, captions.
