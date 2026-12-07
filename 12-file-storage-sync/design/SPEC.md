# File storage and sync: specification
| | |
|---|---|
| Status | Draft 1 |
| Scope | A user's file tree, synchronised across devices, with history and conflict handling |
| Stack | Java 25, Spring Boot 4.2, PostgreSQL 19, S3-compatible storage |

## 1. Requirements
| ID | Requirement |
|---|---|
| F1 | A user stores files at absolute paths (`/docs/a.txt`), up to 1 GiB each. |
| F2 | **Delta upload:** a client sends only the chunks the server does not yet hold for that user; editing one part of a big file uploads about one chunk. An insertion at the start of a file does not re-upload the rest. |
| F3 | **Deduplication:** the same bytes are stored once, across files, versions and users. |
| F4 | **Versions:** every commit is a new version; the last 20 are kept per file and can be read or restored. |
| F5 | **Change journal:** each user has a gap-free sequence of changes (create, edit, delete, rename). A device keeps a cursor, asks for changes after it, and can long-poll. |
| F6 | **Conflicts:** a commit names the version it was based on. If the file moved on, the first commit wins and the later content is saved as `name (conflicted copy from DEVICE DATE).ext`; nothing is overwritten or lost. |
| F7 | Retrying a commit (lost response) has no effect beyond the first success. |
| F8 | Delete and rename: delete of a stale version is refused (an edit wins over a delete); rename moves no data; a deleted path can be created again. |
| N1 | **Confidentiality across users:** knowing a chunk's hash must not let anyone read or reference it; a user must have uploaded the bytes themselves. |
| N2 | Garbage collection never removes a chunk that is, or is about to be, referenced. |
| N3 | Nodes are stateless; all coordination is in PostgreSQL. |
| N4 | Design target: 10 M users, 100 PB stored, 50 k commits/s peak (see 14: arithmetic, not measured). |

## 2. Data model in one picture
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--data-model-in-one-picture.dark.svg">
  <img alt="Data model in one picture diagram" src="diagrams/spec--data-model-in-one-picture.light.svg">
</picture>
A file is a path, a current version number, and a list of versions; a version is an ordered list of chunk hashes (a manifest). Chunks are immutable and shared.

## 3. Protocol (client)
1. Cut the file into content-defined chunks; hash each with SHA-256.
2. `POST /chunks/missing` with the hashes → those the *user* has not yet uploaded.
3. `PUT /chunks/{hash}` for each missing one (server re-hashes the bytes).
4. `POST /files/commit {path, baseVersion, deviceId, chunks:[{hash,size}]}` → 201 new version, 200 unchanged (a retry), 202 conflicted copy.
5. Other devices: `GET /changes?cursor=N&wait=25` → `GET /files/meta?path=` → `GET /chunks/{hash}` for chunks not in their local cache → reassemble.

## 4. Why content-defined chunking
Fixed 1 MiB blocks: inserting one byte at the front shifts every later block, so the whole file re-uploads. Content-defined: a boundary is where a rolling hash of the last 64 bytes matches a pattern, so boundaries move with the content; after an edit the cutter re-synchronises at the next old boundary and everything after is the same chunks. `ChunkerTest` shows this: an insertion of 100 bytes in 2 MB changes ≤ 4 chunks; fixed-size chunks share ≤ 1. Sizes are normalised between 256 KiB and 4 MiB around a 1 MiB average (small chunks cost metadata, big ones cost re-upload).

## 5. Conflict rules
| Commit base vs current | Result |
|---|---|
| equals current | new version |
| differs, content identical to current | success, `unchanged` (retry) |
| differs | conflicted copy at a new path (a retry of it is recognised) |
| no base, path free or deleted | create |
| no base, path exists | conflicted copy |
| base given, path never existed | 404 |
| delete with a stale base | 409, the edit wins |

## 6. Garbage collection
A chunk is garbage when no stored version lists it and nobody has used it for an hour (the grace period protects chunks that were just uploaded and not yet committed). GC takes an exclusive advisory lock; every upload and commit holds the shared lock for its transaction, so GC and a writer never interleave: a commit that verified its chunks cannot lose them. GC deletes database rows first, then the bytes; a failed byte delete leaves a harmless orphan.

## 7. Failure modes
| Failure | Behaviour |
|---|---|
| Client dies mid-upload | uploaded chunks stay (and count as uploaded for the user); the next attempt sends only the rest |
| Commit response lost | retry returns `unchanged` (or the same conflicted copy) |
| Node dies | any node serves any request; commits are one transaction |
| Object storage down | uploads and downloads fail (5xx); metadata reads still work |
| Chunk bytes lost | download 500 `CHUNK_LOST`; the client re-uploads and a new commit repairs it (open: background scrubbing) |
| Two devices commit at once | the account row lock orders them; one wins, one conflicts |

## 8. Security
Bearer token; every query is scoped to the owner; proof of possession for chunks (N1) closes the "hash guessing" leak of cross-user dedup, at the price of still uploading bytes the server already has (a known trade-off: ADR 0003); paths normalised to Unicode NFC, no `..`; chunk size and file size limits; the server re-hashes every uploaded chunk. Open: client-side encryption (breaks cross-user dedup), sharing and ACLs, quotas, rate limits, malware scanning.
