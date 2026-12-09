# 0. Video streaming: upload, encode, play

Length: about 7 minutes (about 900 words). Checked against: [HLD](../01-high-level-design.md), [11 diagrams](../11-system-module-service-diagrams.md), [09 API](../09-api-catalogue.md), `application.yml`, `deploy/compose/nginx.conf`.
Acronyms spelled out: HLS (H T T P Live Streaming), CDN (content delivery network), API, HTTP, MP4, ID (I D).

## Scene 1: Opening (20 s)
**On screen:** title; a play button.
**Narration:** This video is presented by Jayasekhar Konduru. You press play, and a video starts in a second, on a phone or a television, on a fast line or a slow one. Behind that is a pipeline: upload, encode, and deliver. Let us walk through it once.

## Scene 2: Three steps, five states (90 s)
**On screen:** THE REQUESTS: `POST /api/v1/videos {"title":"Demo"}` → `201`, status UPLOADING. `PUT /api/v1/videos/{id}/source` (raw body, `video/mp4`) → `202`, QUEUED. Later `GET /api/v1/videos/{id}` → READY with `playbackUrl`. States: UPLOADING → QUEUED → PROCESSING → READY, or FAILED.
**Narration:** There are three steps. First, create a video record with a title. It starts as uploading. Second, upload the file as a raw body. It is stored, and the video is queued. A worker will pick it up. Third, ask for the video. When it is ready, the answer carries a playback address. [pause] The states are few. Uploading, queued, processing, ready, and failed.

## Scene 3: Who does what (90 s)
**On screen:** diagram: video-1 :20081, video-2 :20082 (API and workers in one process); PostgreSQL (videos table = queue); object storage (source, HLS files); CDN edge :20080 (nginx cache) in front.
**Narration:** The pieces are few. Two video nodes take uploads, run the encoder, and serve playback. PostgreSQL holds one row for each video, and that row is also the job. Object storage holds the uploaded source and the produced files. And in front of the nodes stands the edge, a cache. Viewers talk to the edge, never to the nodes directly.

## Scene 4: Encode (120 s)
**On screen:** INPUT: a 1280 by 720 source. Steps: probe → choose the ladder → encode each rung into four second segments → poster picture → master playlist (last) → READY. RESULT: renditions 240p, 360p, 480p, 720p.
**Narration:** Here is the input. A source of one thousand two hundred eighty by seven hundred twenty pixels. [pause] The worker probes it, to learn the size and length. It chooses which qualities to make. It never makes one larger than the source, so four, from two forty p to seven twenty p. Each is cut into segments of four seconds. It takes a poster picture. And only at the end does it write the master playlist, which lists the qualities. [pause] Here is the result. The video becomes ready, with four renditions.

## Scene 5: Play (100 s)
**On screen:** `GET /api/v1/play/{id}/master.m3u8` → list of renditions; the player picks one, then fetches `720p/index.m3u8` and `720p/seg_00000.ts`, `seg_00001.ts`, …; headers: segments `Cache-Control: public, max-age=31536000, immutable`.
**Narration:** Playback is plain H T T P. The player fetches the master playlist. It chooses a quality that fits the connection. Then it fetches that quality's playlist, and the segments, one after another. If the connection gets slower, the player switches to a lower quality at the next segment. [pause] Segments never change once written. So they are marked as cacheable for a year, and the edge keeps them.

## Scene 6: Proof (50 s)
**On screen:** smoke test: real encoder, 720p source → 240p, 360p, 480p, 720p; edge: first request MISS, second HIT.
**Narration:** The smoke test runs the whole pipeline with the real encoder, on the compose stack. A seven twenty p source produces four renditions. And through the edge, the first request for a segment is a miss. The second is a hit.

## Scene 7: What is honest (40 s)
**On screen:** not built: live streaming, DRM, per-title encoding, thumbnails strip, load test.
**Narration:** What is not here. No live streaming. No copy protection. No per video tuning of quality. And no load test. The numbers for capacity are arithmetic.

## Scene 8: Closing (15 s)
**Narration:** Upload once, encode once, and let the edge do the rest. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
