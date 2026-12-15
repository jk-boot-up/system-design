# YouTube sheet: Cart Service: Redis Carts, Live Prices and Exactly-once Emptying

Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for it.**

## Title

Cart Service: Redis Carts, Live Prices and Exactly-once Emptying

## Description

The cart service of an e-commerce platform: carts as Redis hashes with an expiry set in the same Lua script, prices read live from the catalog, a pricing pending mode when it is down, and a cart emptied exactly once per order.

The full course, every part in one video: The E-commerce Platform: Full System Design Course.

Source code, diagrams and the animated walkthrough: github.com/jk-boot-up/system-design (e-commerce)

Chapters:

```
00:00 Introduction
00:26 What It Does, and Does Not
00:51 What the Letters Stand For
01:07 Where It Sits
01:24 What It Guarantees
01:52 RedisCartRepository: a Line and Its Expiry, Together
02:16 CartService: Merge, Snapshot, Empty Once
02:36 When Things Fail
03:06 The Decisions Behind It
03:30 Thanks for Watching
```

## Tags

shopping cart, redis, lua, idempotency, circuit breaker, system design, e-commerce, microservices, software architecture, Jayasekhar Konduru, jk-boot-up

## Playlist

E-commerce System Design: Services, position 4 of 11.

## Files

| What | File |
| --- | --- |
| Video (04:03) | `video/b4-cart-explained.mp4` |
| Captions | `video/b4-cart-explained.srt` |
| Thumbnail | `docs/thumbnail.png` (1280×720) |

## Settings

Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; category Science & Technology; language English; captions from the `.srt`. Never announce a next video.

## Checks

- [x] title at most 100 characters (64)
- [x] description has no URL scheme and no angle brackets
- [x] description at most 5,000 characters (226)
- [x] tags at most 500 characters (142)
- [x] chapters start at 00:00, at least three (10)
- [ ] length 5 to 12 minutes (04:03)
- [ ] watched by the author: sound, captions against slides, thumbnail
