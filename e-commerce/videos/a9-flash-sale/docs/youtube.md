# YouTube sheet: Flash Sale: Admission Control with a Redis Token Bucket

Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for it.**

## Title

Flash Sale: Admission Control with a Redis Token Bucket

## Description

Surviving a flash sale with admission control: a token bucket per product in Redis, updated by one Lua script, admits 200 requests a second and answers the rest with a fast 429, shown with a real burst of 3,000 requests.

The full course, every part in one video: The E-commerce Platform: Full System Design Course.

Source code, diagrams and the animated walkthrough: github.com/jk-boot-up/system-design (e-commerce)

Chapters:

```
00:00 Introduction
00:28 The Scenario
00:45 The Words
01:07 What the Letters Stand For
01:23 Step 1: Thousands at Once
01:33 Step 2: One Bucket per SKU, in Redis
01:50 The Limits, as Configured
02:09 RedisTokenBuckets: the Bucket in One Lua Script
02:37 Step 3: The Rest Get 429 at Once
02:51 A Real Burst Against the Running Stack
03:23 Step 4: Stock Still Cannot Be Oversold
03:39 Step 5: Everything Else Keeps Selling
03:50 Surviving a Flash Sale
04:11 Thanks for Watching
```

## Tags

rate limiting, token bucket, redis lua, flash sale, load shedding, system design, e-commerce, microservices, software architecture, Jayasekhar Konduru, jk-boot-up

## Playlist

E-commerce System Design: Walkthrough, position 10 of 11.

## Files

| What | File |
| --- | --- |
| Video (04:46) | `video/a9-flash-sale-explained.mp4` |
| Captions | `video/a9-flash-sale-explained.srt` |
| Thumbnail | `docs/thumbnail.png` (1280×720) |

## Settings

Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; category Science & Technology; language English; captions from the `.srt`. Never announce a next video.

## Checks

- [x] title at most 100 characters (55)
- [x] description has no URL scheme and no angle brackets
- [x] description at most 5,000 characters (220)
- [x] tags at most 500 characters (152)
- [x] chapters start at 00:00, at least three (14)
- [ ] length 5 to 12 minutes (04:46)
- [ ] watched by the author: sound, captions against slides, thumbnail
