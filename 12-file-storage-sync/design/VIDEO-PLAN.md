# Video plan

How file storage and sync is taught on video. The video rules are the same for every system in this repository, and follow the security repository's video standard: videokit, Piper `en_US-amy-medium` at speed 0.8, −16 LUFS, 1920×1080 layout encoded at 3840×2160, real values on screen, acronyms spelled out, third-person credit. **Files are prepared, never uploaded**; each video gets an upload sheet in `docs/youtube.md`. Nothing here is rendered yet; scripts come first.

| # | Video (5 to 10 min) | Built from | Real values shown |
|---:|---|---|---|
| 0 | File storage and sync: chunks, versions, journal | [HLD](01-high-level-design.md), [11 diagrams](11-system-module-service-diagrams.md) | sync-1 20281, sync-2 20282 |
| 1 | Content-defined chunking | [ADR 0001](adr/0001-content-defined-chunking.md) | a 200-byte insertion sends 1 of 23 chunks |
| 2 | Proof of possession and cross-user dedup | [ADR 0003](adr/0003-proof-of-possession.md), [12 security](12-security-design.md) | a hash alone is not enough |
| 3 | Commit, versions and conflicted copies | [ADR 0004](adr/0004-conflicted-copies.md), [ADR 0006](adr/0006-manifest-in-row.md) | two devices edit the same base version |
| 4 | The change journal and long polling | [ADR 0002](adr/0002-account-lock-journal.md) | 10 racing devices, no gap |
| 5 | Garbage collection safely | [ADR 0005](adr/0005-gc-advisory-lock.md), [15 runbooks](15-runbooks.md) | pruned versions, unreferenced chunks |

**Scripts:** written in [video-scripts](video-scripts/README.md) and checked against the code.

**Order of work:** scripts written and checked against the code and tests, then video 0 rendered and reviewed with the author, then the rest, then one upload sheet each. The long course video is assembled last from the final parts.

**Done when:** every script is checked against the code, every video renders with `.mp4`, `.srt`, thumbnail and sheet, and nothing is uploaded.
