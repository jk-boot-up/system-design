# YouTube sheet: When a Dependency Fails: Circuit Breakers, Fallbacks and Catching Up

Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for it.**

## Title

When a Dependency Fails: Circuit Breakers, Fallbacks and Catching Up

## Description

Graceful degradation in an e-commerce system: when OpenSearch goes down, a circuit breaker and fallback answer searches with a fast 503 while browsing and checkout carry on, and the search index catches up from Kafka when it returns.

The full course, every part in one video: The E-commerce Platform: Full System Design Course.

Source code, diagrams and the animated walkthrough: github.com/jk-boot-up/system-design (e-commerce)

Chapters:

```
00:00 Introduction
00:27 The Scenario
00:47 The Words
01:11 What the Letters Stand For
01:29 Step 1: OpenSearch Goes Down
01:40 Step 2: A Fast, Honest 503
01:57 The Real Fallback, Captured
02:16 FallbackController: One Answer for Every Broken Route
02:34 Step 3: Everything Else Carries On
02:44 Step 4: Nothing Is Lost
03:00 The Catch-up, Captured
03:18 Step 5: The Same Pattern Everywhere
03:38 Degrade, Do Not Fall Over
03:59 Thanks for Watching
```

## Tags

circuit breaker, resilience, graceful degradation, fallback, kafka, system design, e-commerce, microservices, software architecture, Jayasekhar Konduru, jk-boot-up

## Playlist

E-commerce System Design: Walkthrough, position 11 of 11.

## Files

| What | File |
| --- | --- |
| Video (04:34) | `video/a10-dependency-fails-explained.mp4` |
| Captions | `video/a10-dependency-fails-explained.srt` |
| Thumbnail | `docs/thumbnail.png` (1280×720) |

## Settings

Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; category Science & Technology; language English; captions from the `.srt`. Never announce a next video.

## Checks

- [x] title at most 100 characters (68)
- [x] description has no URL scheme and no angle brackets
- [x] description at most 5,000 characters (233)
- [x] tags at most 500 characters (153)
- [x] chapters start at 00:00, at least three (14)
- [ ] length 5 to 12 minutes (04:34)
- [ ] watched by the author: sound, captions against slides, thumbnail
