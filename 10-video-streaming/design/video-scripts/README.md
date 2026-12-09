# Video scripts

Scripts for the videos in the [video plan](../VIDEO-PLAN.md). Written first, checked against the code, rendered later.

| # | Script |
|---:|---|
| 0 | [Video streaming: upload, encode, play](00-overview.md) |
| 1 | [The encoding ladder and no upscaling](01-ladder.md) |
| 2 | [HLS: segments, playlists, master playlist last](02-hls.md) |
| 3 | [A job queue in PostgreSQL](03-job-queue.md) |
| 4 | [Leases, retries and failed uploads](04-leases-and-retries.md) |
| 5 | [The CDN edge and cache hits](05-cdn-edge.md) |

## Rules for every script

- **Pipeline:** videokit narration with Piper `en_US-amy-medium` at speed 0.8, −16 LUFS; slides laid out at 1920×1080 and encoded at 3840×2160. Files are prepared, never uploaded.
- **Scenes:** each has *On screen* (what is shown, with real values) and *Narration* (what is said). A step shows its input and its result in separate labelled boxes, input first.
- **Narration:** third-person credit in the opening ("This video is presented by Jayasekhar Konduru"); acronyms spoken letter by letter ("U R L", "H T T P"); numbers written as words; short sentences; `[pause]` marks a pause; "ID" is spoken "I D"; the closing never names another video.
- **Length:** about 130 spoken words a minute at speed 0.8, so 650 words is about 5 minutes.
- **Accuracy:** every number and name was taken from the code, the tests or the configuration, not from the design text alone; what was checked is listed in each script's header.

Checked against `video-service` (`core/Ladder`, `MasterPlaylist`, `Ffmpeg`, `service/TranscodeWorker`, `VideoStore`, `api/VideoController`, `application.yml`), `deploy/compose/nginx.conf`, the ADRs and [09 API](../09-api-catalogue.md).
Ladder sizes, bandwidth values and the master playlist were computed with the code's own formulas. The segment length is four seconds (the plan said six; corrected).
Said plainly: nothing load tested; one encoder process per job; no DRM, no live streaming, no per-title encoding; measured: the real pipeline on the compose stack, a 720p source giving the 240p to 720p ladder, and the edge answering MISS then HIT.
