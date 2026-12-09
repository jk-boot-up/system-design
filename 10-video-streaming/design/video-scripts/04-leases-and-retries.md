# 4. Leases, retries and failed uploads

Length: about 7 minutes (about 850 words). Checked against: [ADR 0005](../adr/0005-lease-based-retry.md), [15 runbooks](../15-runbooks.md), `service/VideoStore.java` (`claim`, `failed`), `service/TranscodeWorker.java`, `application.yml` (`lease-ttl: 30m`, `max-attempts: 3`, `max-duration-minutes: 120`, `max-source-mb: 500`, `process-timeout: 20m`).
Acronyms spelled out: API, ffmpeg (said as written), MB (megabytes).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Encoders crash. Machines restart. Files are not always videos. A pipeline is judged by what it does then.

## Scene 2: The lease (110 s)
**On screen:** timeline. t = 0: node 1 claims video X, `lease_until = t + 30 min`. t = 8 min: node 1 is killed. t = 30 min: lease passes. t = 30 min + 2 s: node 2's claim query matches `status = PROCESSING AND lease_until < now` → takes X, attempts = 2.
**Narration:** A claim sets a lease of thirty minutes. Here is the input. Node one claims a video, and is killed eight minutes later. [pause] A dead worker cannot tell anyone. So nobody has to. It simply stops, and the lease runs out. After thirty minutes, the claim query matches this row again, since it is still processing, with an old lease. Node two takes it. The attempt count goes to two. [pause] Nothing watches the workers, and nothing needs repair.

## Scene 3: The two kinds of failure (120 s)
**On screen:** TRANSIENT (ffmpeg crashed, storage error) → back to QUEUED, up to 3 attempts, then FAILED. PERMANENT (not a video; longer than 120 minutes) → FAILED at once. Limits: source up to 500 MB; one process up to 20 minutes.
**Narration:** Failures come in two kinds. A transient one might work next time. The encoder crashed, or storage hiccupped. The video goes back to queued, with the error noted, up to three attempts. After the third, it is failed. [pause] A permanent one cannot be fixed by trying again. The file is not a video. Or it is longer than a hundred twenty minutes. Retrying only wastes an encoder. So the video is failed at once, with the reason. [pause] Two limits protect the nodes. The upload is limited to five hundred megabytes, and a process is stopped after twenty minutes.

## Scene 4: Clean replays (70 s)
**On screen:** each attempt starts by deleting `hls/{id}/`; the temporary working folder is always removed.
**Narration:** A retry must not inherit the debris of the one before. So each attempt begins by deleting the output folder of this video. The temporary working folder on the node is deleted in every case, success or failure.

## Scene 5: What the user sees (70 s)
**On screen:** `GET /api/v1/videos/{id}` → `{"status":"FAILED","error":"unsupported: longer than 120 minutes"}`; upload twice → `409 ALREADY_UPLOADED`; empty upload → `400 EMPTY_UPLOAD`; wrong type → `415`; too large → `413 TOO_LARGE`.
**Narration:** The video record shows the state and the error text. A second upload to the same video is four zero nine. An empty upload is four hundred. A file that is not marked as a video is four fifteen. Too large is four thirteen. These are refused at the door, before any job exists.

## Scene 6: The runbook (60 s)
**On screen:** runbook: QUEUE GROWING → count QUEUED, oldest age, scale workers, look for a video eating attempts. STUCK PROCESSING → lease 30 min; force sooner with `lease_until = now()`. FAILED → read `error`; after a fix set QUEUED with attempts 0.
**Narration:** The runbook is short. Queue growing? Count the queued videos and the oldest age. Add workers, and look for one video that keeps failing and eats attempts. [pause] Stuck in processing? The lease is thirty minutes. To force it sooner, set the lease to now. [pause] Failed? Read the error. After a fix, set the row back to queued with zero attempts. There is no admin screen for it today.

## Scene 7: Closing (15 s)
**Narration:** Leases turn a crash into a delay. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
