# 15 Runbooks
**Queue growing**: count QUEUED and the oldest age; are workers running (every node does unless disabled)? scale worker pods; look for a video that keeps failing and eating attempts (3 max).
**A video FAILED**: read `error`. `unsupported: …` is the file (tell the user); an ffmpeg error after 3 attempts needs a look at the worker log; after a fix set the row back to QUEUED with attempts 0 (the rerun wipes `hls/{id}/` first).
**Stuck PROCESSING**: lease 30 min; after it expires another worker takes it. To force it sooner, set `lease_until = now()`.
**Playback 404 for a READY video**: file name outside the whitelist, wrong rendition, or the blob is missing (storage incident): re-queue to rebuild.
**Object storage down**: uploads fail with 5xx; cached playback continues until entries expire (playlists 5 min).
**Origin overloaded**: check edge hit ratio and the cache lock; a CDN in front is the fix, not scaling nodes.
**Deleting a video**: removes the row, source and all renditions; edge copies live until their TTL (segments up to a year unless purged).
