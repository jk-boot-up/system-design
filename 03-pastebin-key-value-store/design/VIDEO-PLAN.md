# Video plan

How the pastebin and key-value store is taught on video. Same rules as the [e-commerce plan](../../e-commerce/design/VIDEO-PLAN.md) sections 4 to 6 and the security repository's video standard: videokit, Piper `en_US-amy-medium` at speed 0.8, −16 LUFS, 1920×1080 layout encoded at 3840×2160, real values on screen, acronyms spelled out, third-person credit. **Files are prepared, never uploaded**; each video gets an upload sheet in `docs/youtube.md`. Nothing here is rendered yet; scripts come first.

| # | Video (5 to 10 min) | Built from | Real values shown |
|---:|---|---|---|
| 0 | The Dynamo-style store and the pastebin on top | [HLD](01-high-level-design.md), [11 diagrams](11-system-module-service-diagrams.md) | 4 nodes, ports 19201 to 19204, paste-service 19280 |
| 1 | Consistent hashing and replication | [ADR 0001](adr/0001-dynamo-style.md), [ADR 0006](adr/0006-static-membership.md) | a key to its three replicas |
| 2 | Vector clocks and conflicts | [ADR 0002](adr/0002-vector-clocks.md) | two concurrent writes, two siblings |
| 3 | Quorums, sloppy quorum, hinted handoff, read repair | [ADR 0003](adr/0003-sloppy-quorum.md) | a node stopped, 20 pastes written, 14 hints delivered |
| 4 | Paste ids, delete tokens and expiry | [ADR 0004](adr/0004-paste-ids-and-tokens.md) | one paste created, read, expired |
| 5 | What is not durable yet: in-memory first | [ADR 0005](adr/0005-in-memory-first.md), [15 runbooks](15-runbooks.md) | all replicas restarting, the write-ahead log plan |

**Scripts:** written in [video-scripts](video-scripts/README.md) and checked against the code.

**Order of work:** scripts written and checked against the code and tests, then video 0 rendered and reviewed with the author, then the rest, then one upload sheet each. The long course video is assembled last from the final parts, as in the e-commerce plan.

**Done when:** every script is checked against the code, every video renders with `.mp4`, `.srt`, thumbnail and sheet, and nothing is uploaded.
