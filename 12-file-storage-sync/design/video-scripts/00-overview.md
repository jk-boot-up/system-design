# 0. File storage and sync: chunks, versions, journal

Length: about 7 minutes (about 900 words). Checked against: [HLD](../01-high-level-design.md), [11 diagrams](../11-system-module-service-diagrams.md), [09 API](../09-api-catalogue.md), `application.yml`, `tests/e2e/SyncSmoke.java`.
Acronyms spelled out: API, SHA (Secure Hash Algorithm), MiB (mebibytes), ID (I D).

## Scene 1: Opening (20 s)
**On screen:** title; two laptops and a phone with the same folder.
**Narration:** This video is presented by Jayasekhar Konduru. You save a file on one laptop. A moment later it is on your phone. If you edit it in two places at once, nothing is lost. Behind that is a small set of ideas: chunks, versions and a journal.

## Scene 2: What the client does (110 s)
**On screen:** INPUT: a 6 MB file. Steps: 1 cut into chunks and hash each (SHA-256) → 2 `POST /api/v1/chunks/missing {"hashes":[…]}` → 3 `PUT /api/v1/chunks/{hash}` for each missing → 4 `POST /api/v1/files/commit {"path","baseVersion","deviceId","chunks":[{hash,size}]}`. RESULT: `201 {version:1}`.
**Narration:** Here is the input. A file of six megabytes. [pause] The client cuts it into chunks, and computes a hash of each. It asks the server which chunks are missing. It uploads only those. Then it commits the file as a list of chunks. [pause] Here is the result. Version one. A file is nothing but an ordered list of chunk hashes.

## Scene 3: The pieces (80 s)
**On screen:** sync-1 :20281, sync-2 :20282; PostgreSQL (files, versions, chunks, journal); object storage (chunk bytes by hash).
**Narration:** Two sync nodes keep no state. PostgreSQL holds the files, their versions, the list of chunks, and a journal of changes. Object storage holds the bytes of each chunk, named by its hash. Chunks are never changed, so they are safe to share and to cache.

## Scene 4: A small edit (80 s)
**On screen:** INPUT: 200 bytes inserted at the front of the 6 MB file. RESULT: 23 chunks; 1 sent; version 2.
**Narration:** Here is the input. Two hundred bytes added at the very front of the file. [pause] Because the chunk boundaries follow the content, only the first chunk changes. The smoke test sends one chunk out of twenty three. Version two is committed. The same edit with fixed blocks would shift every block, and resend the whole file.

## Scene 5: Two devices (90 s)
**On screen:** INPUT: laptop and phone both edit version 3. RESULT: first commit → version 4; second → `202 conflict:true`, saved as `/docs/report (conflicted copy from phone 2026-12-07).txt`. Both survive.
**Narration:** Here is the input. The laptop and the phone both edit version three, and both commit. The first becomes version four. [pause] The second says it was based on version three, but the file moved on. It is not rejected, and it does not overwrite. It is saved beside the file, as a conflicted copy, with the device and the date in its name. Both versions survive, and the user chooses.

## Scene 6: Learning of changes (60 s)
**On screen:** `GET /api/v1/changes?cursor=41&wait=30` → `{changes:[{seq:42,path,version,…}], nextCursor:42}`.
**Narration:** Every commit writes a line in a journal, numbered for each user. A device asks for the lines after its cursor. If there are none, the server holds the request for up to thirty seconds, and answers the moment one appears. That is how a change reaches other devices within a second.

## Scene 7: What is honest (40 s)
**On screen:** open: challenge-response for the first upload, text merge, load test, sharding.
**Narration:** Be clear about the limits. Dedup across users still needs every user to send the bytes once. Binary files cannot be merged. Capacity numbers are arithmetic. And nothing is sharded yet.

## Scene 8: Closing (15 s)
**Narration:** A file is a list of chunks, and a change is a line in a journal. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
