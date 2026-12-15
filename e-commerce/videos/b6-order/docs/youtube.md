# YouTube sheet: Order Service: Idempotency Keys, an Orchestrated Saga and Monthly Partitions

Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for it.**

## Title

Order Service: Idempotency Keys, an Orchestrated Saga and Monthly Partitions

## Description

The order service of an e-commerce platform: one order per idempotency key, a checkout saga that saves every step so a recovery job can finish it, UUIDv7 order IDs and monthly partitions.

The full course, every part in one video: The E-commerce Platform: Full System Design Course.

Source code, diagrams and the animated walkthrough: github.com/jk-boot-up/system-design (e-commerce)

Chapters:

```
00:00 Introduction
00:25 What It Does, and Does Not
00:52 What the Letters Stand For
01:06 Where It Sits
01:20 What It Guarantees
01:48 JdbcOrderRepository.insert: the Key Goes In First
02:10 CheckoutSaga: Each Outcome, Its Own Path
02:33 UUIDv7 and Monthly Partitions
03:04 When Things Fail
03:27 Thanks for Watching
```

## Tags

saga pattern, idempotency, orchestration, uuidv7, partitioning, system design, e-commerce, microservices, software architecture, Jayasekhar Konduru, jk-boot-up

## Playlist

E-commerce System Design: Services, position 6 of 11.

## Files

| What | File |
| --- | --- |
| Video (04:04) | `video/b6-order-explained.mp4` |
| Captions | `video/b6-order-explained.srt` |
| Thumbnail | `docs/thumbnail.png` (1280×720) |

## Settings

Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; category Science & Technology; language English; captions from the `.srt`. Never announce a next video.

## Checks

- [x] title at most 100 characters (76)
- [x] description has no URL scheme and no angle brackets
- [x] description at most 5,000 characters (187)
- [x] tags at most 500 characters (149)
- [x] chapters start at 00:00, at least three (10)
- [ ] length 5 to 12 minutes (04:04)
- [ ] watched by the author: sound, captions against slides, thumbnail
