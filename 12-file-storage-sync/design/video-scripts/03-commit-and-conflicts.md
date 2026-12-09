# 3. Commit, versions and conflicted copies

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0004](../adr/0004-conflicted-copies.md), [ADR 0006](../adr/0006-manifest-in-row.md), `service/SyncService.java` (`commit`, `conflictedCopy`, `delete`), `core/Paths.java`, `application.yml` (`keep-versions: 20`, `max-chunks-per-file: 20000`), tests `theSecondOfTwoConcurrentEditsBecomesAConflictedCopyAndNothingIsLost`, `tenDevicesEditTheSameFileFromTheSameVersionOneWinsNineAreKept`, `deleteMoveAndRestore`.
Acronyms spelled out: API, GIN (generalised inverted index), JSON.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Two people edit the same file. Whose version wins? For ordinary files, the honest answer is: both.

## Scene 2: The commit (110 s)
**On screen:** THE REQUEST: `POST /api/v1/files/commit {"path":"/docs/report.txt","baseVersion":3,"deviceId":"laptop","chunks":[{hash,size},…]}`. Checks, in one transaction: all chunks uploaded by this user → else `422 MISSING_CHUNKS`; file at `baseVersion`? RESULT: `201 {version:4}`.
**Narration:** A commit says: here is the new content of this path, and I started from version three. In one transaction the server locks the user's account. It checks that every chunk was uploaded by this user. Otherwise the answer is four twenty two, and lists the missing ones. [pause] Then it compares the base with the current version. If they match, the file moves to version four, a version row is added, and a line is written in the journal.

## Scene 3: Same content twice (50 s)
**On screen:** same manifest as the current version → `200 {unchanged:true}`.
**Narration:** If the new content is identical to the current version, the answer is two hundred, unchanged. That makes a retry after a lost response safe. Nothing new is written.

## Scene 4: First commit wins (130 s)
**On screen:** INPUT: file at version 3. Laptop commits base 3 → version 4. Phone commits base 3 → base ≠ current. RESULT: `202 {conflict:true, path:"/docs/report (conflicted copy from phone 2026-12-07).txt"}`; the original stays at version 4.
**Narration:** Here is the input. The file is at version three. The laptop commits, based on three. It becomes four. Then the phone commits, also based on three. [pause] The file is no longer at three. The server does not overwrite, and does not refuse. It saves the phone's content at a new path, with the device name and the date. The answer is two zero two, conflict, and the new path. [pause] Both versions exist. The user compares them and decides. For arbitrary binary files, there is no safe automatic merge.

## Scene 5: A retried conflict (60 s)
**On screen:** same conflicted content again → recognised by equal manifest → the same copy returned; a different one → name gets ` 2`, ` 3`, … up to 999.
**Narration:** What if the phone retries because the response was lost? The server sees a conflicted copy with the same content already exists, and returns it. No second copy. A different content gets a number added to the name. After many hundred copies, the answer is four zero nine, resolve them first.

## Scene 6: Ten devices (60 s)
**On screen:** 10 devices commit the same base at once → 1 new version, 9 conflicted copies, none lost.
**Narration:** The test sends ten commits from the same base version, together. One wins. Nine become conflicted copies. Nothing is lost.

## Scene 7: Deletes, moves, restores (80 s)
**On screen:** `delete` with a stale base → `409 VERSION_CONFLICT {currentVersion}`; deletes are versions (tombstones). `move` → new path; `restore {path, version}` → a new version with old content; only the last 20 versions are kept.
**Narration:** A delete is a version too. A delete based on an old version is refused, because an edit wins over a delete. A move creates the file at a new path. A restore makes a new version with old content. Only the last twenty versions are kept, so older ones cannot be restored.

## Scene 8: Chunk lists in the row (50 s)
**On screen:** `versions.hashes text[]`, GIN index; limit 20,000 chunks per file.
**Narration:** A version keeps its chunk list as an array in its own row. A manifest is always read and written whole, so one row for each chunk would be wasteful. An index on the array answers the question: is this chunk used anywhere? The limit is twenty thousand chunks a file.

## Scene 9: Closing (15 s)
**Narration:** Keep both, and let the person choose. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
