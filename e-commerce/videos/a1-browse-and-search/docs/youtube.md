# YouTube sheet: Browse and Search: Edge Cache, Redis Cache-Aside and an OpenSearch Read Model

Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for it.**

## Title

Browse and Search: Edge Cache, Redis Cache-Aside and an OpenSearch Read Model

## Description

Browsing and search in an e-commerce system: how product pages are answered from an edge cache and Redis with jitter and single-flight loading, and how search answers from an OpenSearch read model fed by events, inside tested latency budgets.

The full course, every part in one video: The E-commerce Platform: Full System Design Course.

Source code, diagrams and the animated walkthrough: github.com/jk-boot-up/system-design (e-commerce)

Chapters:

```
00:00 Introduction
00:28 The Scenario
00:52 The Words
01:24 What the Letters Stand For
01:46 Step 1: The Edge May Answer Alone
02:00 The Edge Cache, Captured
02:16 Step 2: Redis First
02:30 Step 3: On a Miss, PostgreSQL, Then Store
02:41 CatalogService.product: Cache-Aside, Loaded Once
03:04 RedisProductCache.expiry: Ten Minutes, Give or Take
03:27 Step 4: Search Reads Its Own Model
03:51 A Real Search, Captured
04:10 Step 5: Inside the Budgets
04:28 Why Reads Are Cheap
04:47 Thanks for Watching
```

## Tags

caching, redis, cache aside, opensearch, read model, cqrs, system design, e-commerce, microservices, software architecture, Jayasekhar Konduru, jk-boot-up

## Playlist

E-commerce System Design: Walkthrough, position 2 of 11.

## Files

| What | File |
| --- | --- |
| Video (05:23) | `video/a1-browse-and-search-explained.mp4` |
| Captions | `video/a1-browse-and-search-explained.srt` |
| Thumbnail | `docs/thumbnail.png` (1280×720) |

## Settings

Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; category Science & Technology; language English; captions from the `.srt`. Never announce a next video.

## Checks

- [x] title at most 100 characters (77)
- [x] description has no URL scheme and no angle brackets
- [x] description at most 5,000 characters (242)
- [x] tags at most 500 characters (143)
- [x] chapters start at 00:00, at least three (15)
- [x] length 5 to 12 minutes (05:23)
- [ ] watched by the author: sound, captions against slides, thumbnail
