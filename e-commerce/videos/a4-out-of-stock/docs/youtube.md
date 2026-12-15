# YouTube sheet: Out of Stock: How a Conditional Update Prevents Overselling

Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for it.**

## Title

Out of Stock: How a Conditional Update Prevents Overselling

## Description

What happens when a checkout meets an empty shelf: the stock reservation is one conditional update that cannot oversell, payment is never called, and the customer gets a clear 409 naming the product.

The full course, every part in one video: The E-commerce Platform: Full System Design Course.

Source code, diagrams and the animated walkthrough: github.com/jk-boot-up/system-design (e-commerce)

Chapters:

```
00:00 Introduction
00:31 The Scenario
00:50 The Words
01:12 What the Letters Stand For
01:33 Step 1: Ada Presses Place Order
01:50 Step 2: The Gateway Checks
02:01 Step 3: A PENDING Order and a Snapshot
02:17 Step 4: The Reservation Fails
02:34 The Update That Cannot Oversell
02:56 Step 5: Cancel, and Never Call Payment
03:09 CheckoutSaga: the Reservation Comes Before Payment
03:31 Step 6: 409 Conflict
03:45 The Real Answer, Captured From the Running Stack
04:10 Why Nothing Was Charged
04:31 Thanks for Watching
```

## Tags

overselling, inventory, race condition, conditional update, postgresql, system design, e-commerce, microservices, software architecture, Jayasekhar Konduru, jk-boot-up

## Playlist

E-commerce System Design: Walkthrough, position 5 of 11.

## Files

| What | File |
| --- | --- |
| Video (05:07) | `video/a4-out-of-stock-explained.mp4` |
| Captions | `video/a4-out-of-stock-explained.srt` |
| Thumbnail | `docs/thumbnail.png` (1280×720) |

## Settings

Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; category Science & Technology; language English; captions from the `.srt`. Never announce a next video.

## Checks

- [x] title at most 100 characters (59)
- [x] description has no URL scheme and no angle brackets
- [x] description at most 5,000 characters (199)
- [x] tags at most 500 characters (157)
- [x] chapters start at 00:00, at least three (15)
- [x] length 5 to 12 minutes (05:07)
- [ ] watched by the author: sound, captions against slides, thumbnail
