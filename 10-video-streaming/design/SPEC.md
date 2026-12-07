# Video streaming: specification
| | |
|---|---|
| Status | Draft 1 |
| Scope | Upload, transcode to adaptive bitrate, deliver through a CDN |
| Stack | Java 25, Spring Boot 4.2, PostgreSQL 19, S3-compatible storage, ffmpeg (HLS, H.264/AAC) |

## 1. Requirements
| ID | Requirement |
|---|---|
| F1 | An authenticated user creates a video (title), uploads one source file (≤ 500 MB, video/*), and sees its status: UPLOADING → QUEUED → PROCESSING → READY or FAILED. |
| F2 | The source is encoded into an HLS ladder: renditions 240p/360p/480p/720p/1080p named by the short side, **never larger than the source**, at least the lowest rung. |
| F3 | A master playlist lists all renditions with BANDWIDTH and RESOLUTION so players switch quality by themselves (adaptive bitrate). |
| F4 | Playback files are served only for READY videos, only whitelisted names; segments are immutable (cache one year), playlists cached 5 minutes. |
| F5 | An unplayable file fails at once (no retries); a transient failure is retried up to 3 times. |
| F6 | The owner can delete a video; its source and all renditions are removed. |
| N1 | Encoding is asynchronous and horizontally scalable: any number of workers, a job is never run by two at once, a dead worker's job is taken over. |
| N2 | A viewer never sees a half-built video: the master playlist is written last, the row flips to READY only after that. |
| N3 | Origin load is bounded by the edge cache: a burst for one uncached segment becomes one origin request. |
| N4 | Design target: 1 M viewers streaming at 2.5 Mbit/s average and 10 k uploaded hours/day (see 14: arithmetic, not measured). |

## 2. Architecture
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--architecture.dark.svg">
  <img alt="Architecture diagram" src="diagrams/spec--architecture.light.svg">
</picture>
**Why a database queue.** The job is one row that already has to exist; `FOR UPDATE SKIP LOCKED` gives atomic claim, ordering and visibility without another system. At millions of jobs a day move to a broker (open item).
**Why blobs, not the database.** Video bytes are large, written once, read many times, and need cheap storage and a CDN; the database holds only metadata.
**Ladder.** Fixed rungs (400–5000 kbit/s video) rather than per-title encoding; see ADR 0003.
**Idempotent reruns.** A retry deletes `hls/{id}/` first, so a crash mid-upload cannot leave a mixed set.

## 3. Failure modes
| Failure | Behaviour |
|---|---|
| Worker crashes mid-encode | lease expires (30 min), another worker re-claims, attempt count rises, output prefix wiped and rewritten |
| ffmpeg fails on a valid file | retried up to 3 times, then FAILED with the error |
| Not a video / too long | FAILED immediately, `unsupported: …` |
| Object storage down | uploads fail with 5xx; READY videos still play from edge cache until entries expire |
| Origin down | edge serves cached segments; uncached ones fail |

## 4. Security
Bearer token (HMAC) for create/upload/list/delete; ownership checked; playback is public by video id (ids are random UUIDs). Upload size limited while streaming; content type restricted; the playback path is matched against a whitelist regex (no path traversal). Open: signed, expiring playback URLs; virus scanning; DRM.
