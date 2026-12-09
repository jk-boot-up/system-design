# 2. Proof of possession and cross-user dedup

Length: about 6 minutes (about 780 words). Checked against: [ADR 0003](../adr/0003-proof-of-possession.md), [12 security](../12-security-design.md), `service/SyncService.java` (`missing`, `putChunk`, `getChunk`), test `identicalContentFromAnotherUserCostsNoStorageButStillHasToBeSent`, `aChunkMustHashToItsName`.
Acronyms spelled out: SHA, API, ID (I D).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. If a thousand people store the same film, keep one copy. That is deduplication. But there is a trap in it, which once leaked real data.

## Scene 2: The trap (110 s)
**On screen:** WRONG: `POST /chunks/missing` → server answers "I have it" for any hash it knows. Attacker: guesses or learns hash H → asks → "you have it" → file exists. If H alone grants a download → attacker reads someone else's chunk.
**Narration:** The simple design says: I already have that chunk, do not send it. Now think like an attacker. If I know a hash, or can guess one, I ask the server. If it says it has the chunk, I learn that someone stored it. Worse, if the hash alone lets me download, I can read their data without ever having it. [pause] A well known service had exactly this flaw in its first design.

## Scene 3: Per user ownership (110 s)
**On screen:** tables: `chunks(hash, size, last_used_at)` one row, one stored copy. `owner_chunks(owner, hash)`: only after that user uploaded the bytes. `missing` → hashes not in this user's list. `GET /chunks/{hash}` → 404 unless the user owns it.
**Narration:** The fix is to answer for each user. A chunk counts as yours only after you uploaded its bytes. The question about what is missing is answered from your own list. [pause] So a user who knows a hash, but not the bytes, is told it is missing, and must send the bytes to get it. A download of a chunk you never uploaded is four zero four. [pause] Storage is still saved. One copy of the bytes exists. But the first upload by each user still travels.

## Scene 4: The server checks the bytes (70 s)
**On screen:** `PUT /api/v1/chunks/{hash}`: SHA-256 of the body must equal the name → else `400 HASH_MISMATCH`. Size 1 byte to 8 MiB → else `413 BAD_CHUNK_SIZE`. The same bytes from a second user: no new storage, but ownership recorded.
**Narration:** The upload is the proof. The server computes the hash of the bytes received. If it is not the name in the address, it is refused, with four hundred. A chunk can be from one byte to eight mebibytes. When a second user uploads bytes that already exist, no second copy is stored, but the server notes that this user has the bytes now.

## Scene 5: The test (50 s)
**On screen:** two users, same content: second user's `missing` lists every chunk; after uploads, one stored copy, two owners.
**Narration:** The test uses two users with the same file. The second one is told that every chunk is missing. After both upload, there is one copy in storage and two owners.

## Scene 6: What is left (50 s)
**On screen:** open: challenge-response on random byte ranges saves the bandwidth too. Convergent encryption leaks equality.
**Narration:** The cost is bandwidth for the first upload of each user. A better way is a challenge: ask the client for the hash of random byte ranges of the chunk, which only an owner can answer. That saves the upload as well. It is an open item. Another idea, convergent encryption, reveals which users have the same file.

## Scene 7: Closing (15 s)
**Narration:** Knowing a name is not the same as having the file. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
