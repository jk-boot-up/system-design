# 1. Content-defined chunking

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0001](../adr/0001-content-defined-chunking.md), `core/Chunker.java`, `ChunkerTest`, `tests/e2e/SyncSmoke.java`.
Acronyms spelled out: KiB, MiB, SHA, CDC (content defined chunking), FastCDC (said as written).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Upload a large file, change one line, save. Should the whole file travel again? A good sync tool sends only what changed. That depends on how the file is cut.

## Scene 2: Fixed blocks fail (100 s)
**On screen:** INPUT: file cut into fixed 1 MiB blocks: [B1][B2][B3][B4]. Insert 200 bytes at the front. RESULT: every block boundary moves 200 bytes: B1', B2', B3', B4' all differ → everything is sent again.
**Narration:** The simple way is to cut every one mebibyte. Here is the input. A file of four blocks, and two hundred bytes inserted at the front. [pause] Every later byte moves by two hundred. So every block contains different bytes than before, and has a different hash. The result is that the whole file is sent again, because of a tiny edit.

## Scene 3: Cut where the content says (130 s)
**On screen:** rolling hash over the last 64 bytes; cut where `hash & mask == 0`. The same bytes produce the same cut, wherever they are in the file. After the insertion: the first chunk changes, later cuts land on the same bytes as before → same chunks, same hashes.
**Narration:** The fix is to let the content decide where to cut. A rolling hash looks at a small window of bytes. Where the hash matches a pattern, we cut. The same bytes give the same decision, wherever they sit in the file. [pause] Insert two hundred bytes at the front. The first chunk changes, and the next cut happens at the same place in the old content. After that, every chunk is the same as before, with the same hash. The server already has them. Only the first chunk is sent.

## Scene 4: The gear hash (90 s)
**On screen:** `fp = (fp << 1) + GEAR[byte]`; GEAR: a table of 256 fixed 64-bit numbers made by SplitMix64; one shift and one add per byte.
**Narration:** The hash is called a gear hash. For each byte, shift the running value by one bit, and add a number from a table of two hundred fifty six. That is all. It is very fast. The table is built from a fixed formula, so every client computes the same table. That matters: the clients and the server must agree on every parameter, or chunks cannot be shared.

## Scene 5: Bounded sizes, normalised (110 s)
**On screen:** min 256 KiB, average 1 MiB, max 4 MiB. Before the average: strict mask (fewer cuts). After: loose mask (more cuts). Never cut before min; always cut at max.
**Narration:** Pure content cutting can give tiny chunks, or huge ones. So there are bounds. No chunk is shorter than two hundred fifty six kibibytes, and none is longer than four mebibytes. The average aims at one. [pause] A trick keeps sizes near the average. Before the average size, a stricter pattern is used, so cuts are rare. After it, a looser pattern, so a cut comes soon. That is called normalised chunking, from a family of methods named FastCDC.

## Scene 6: The test and the smoke test (70 s)
**On screen:** unit tests: chunks cover the input exactly, within limits; inserting at the front changes only the first chunks; an edit in the middle changes at most a few chunks. Smoke: 6 MB file, 23 chunks, 200 byte insertion → 1 chunk sent.
**Narration:** The tests check this. The chunks cover the input exactly, within the limits. Inserting at the front changes only the first few chunks. An edit in the middle changes only a few. [pause] The smoke test uses a smaller chunker, so a six megabyte file gives twenty three chunks. A two hundred byte insertion sends one of them.

## Scene 7: The trade (40 s)
**On screen:** smaller chunks: better dedup, smaller re-uploads, more metadata and requests. Rabin fingerprints: classic, slower.
**Narration:** Chunk size is a trade. Smaller chunks save more bandwidth, but need more metadata and more requests. The older Rabin method gives a similar result, and is slower.

## Scene 8: Closing (15 s)
**Narration:** Cut by content, and an edit stays local. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
