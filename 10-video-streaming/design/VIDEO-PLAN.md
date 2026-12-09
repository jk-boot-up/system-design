# Video plan

How video streaming is taught on video. The video rules are the same for every system in this repository, and follow the security repository's video standard: videokit, Piper `en_US-amy-medium` at speed 0.8, −16 LUFS, 1920×1080 layout encoded at 3840×2160, real values on screen, acronyms spelled out, third-person credit. **Files are prepared, never uploaded**; each video gets an upload sheet in `docs/youtube.md`. Nothing here is rendered yet; scripts come first.

| # | Video (5 to 10 min) | Built from | Real values shown |
|---:|---|---|---|
| 0 | Video streaming: upload, encode, play | [HLD](01-high-level-design.md), [11 diagrams](11-system-module-service-diagrams.md) | video nodes 20081 and 20082, CDN edge 20080 |
| 1 | The encoding ladder and no upscaling | [ADR 0003](adr/0003-fixed-ladder-no-upscale.md) | a 480p source gets no 1080p rendition |
| 2 | HLS: segments, playlists, master playlist last | [ADR 0002](adr/0002-hls-segments-on-object-storage.md), [ADR 0004](adr/0004-master-playlist-last.md) | 4 s segments, one master.m3u8 |
| 3 | A job queue in PostgreSQL | [ADR 0001](adr/0001-postgres-job-queue.md) | the claim query with SKIP LOCKED |
| 4 | Leases, retries and failed uploads | [ADR 0005](adr/0005-lease-based-retry.md), [15 runbooks](15-runbooks.md) | dead worker's lease, attempts up to 3 |
| 5 | The CDN edge and cache hits | [03 deployment](03-deployment.md), [14 capacity](14-capacity-and-performance.md) | MISS then HIT on a segment |

**Scripts:** written in [video-scripts](video-scripts/README.md) and checked against the code.

**Order of work:** scripts written and checked against the code and tests, then video 0 rendered and reviewed with the author, then the rest, then one upload sheet each. The long course video is assembled last from the final parts.

**Done when:** every script is checked against the code, every video renders with `.mp4`, `.srt`, thumbnail and sheet, and nothing is uploaded.
