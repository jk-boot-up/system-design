# YouTube sheet: Catalog Service: Optimistic Locking with ETag and If-Match, Cache-Aside and an Outbox

Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for it.**

## Title

Catalog Service: Optimistic Locking with ETag and If-Match, Cache-Aside and an Outbox

## Description

The catalog service of an e-commerce platform: no lost updates with a version column, ETag and If-Match, a Redis cache that never serves an edit's old copy, presigned image uploads, and every change published through the transactional outbox.

The full course, every part in one video: The E-commerce Platform: Full System Design Course.

Source code, diagrams and the animated walkthrough: github.com/jk-boot-up/system-design (e-commerce)

Chapters:

```
00:00 Introduction
00:28 What It Does, and Does Not
00:59 What the Letters Stand For
01:29 Where It Sits
01:45 What It Guarantees
02:10 JdbcProductRepository.update: Only If Nobody Else Did
02:44 CatalogService.product: Cache-Aside Without Stale Writes
03:08 When Things Fail
03:39 The Decisions Behind It
04:06 Thanks for Watching
```

## Tags

optimistic locking, etag, cache aside, postgresql, outbox pattern, system design, e-commerce, microservices, software architecture, Jayasekhar Konduru, jk-boot-up

## Playlist

E-commerce System Design: Services, position 2 of 11.

## Files

| What | File |
| --- | --- |
| Video (04:42) | `video/b2-catalog-explained.mp4` |
| Captions | `video/b2-catalog-explained.srt` |
| Thumbnail | `docs/thumbnail.png` (1280×720) |

## Settings

Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; category Science & Technology; language English; captions from the `.srt`. Never announce a next video.

## Checks

- [x] title at most 100 characters (85)
- [x] description has no URL scheme and no angle brackets
- [x] description at most 5,000 characters (242)
- [x] tags at most 500 characters (152)
- [x] chapters start at 00:00, at least three (10)
- [ ] length 5 to 12 minutes (04:42)
- [ ] watched by the author: sound, captions against slides, thumbnail
