# YouTube sheet: Cancellation and Refund: A Saga in Reverse

Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for it.**

## Title

Cancellation and Refund: A Saga in Reverse

## Description

Cancelling a confirmed order in an e-commerce system: an ownership check that answers 404 for other people's orders, a saved cancelling state, refund and stock return retried by a recovery job, and an order cancelled event that triggers the email and a stock safety net.

The full course, every part in one video: The E-commerce Platform: Full System Design Course.

Source code, diagrams and the animated walkthrough: github.com/jk-boot-up/system-design (e-commerce)

Chapters:

```
00:00 Introduction
00:27 The Scenario
00:47 The Words
01:10 What the Letters Stand For
01:23 Step 1: Ada Cancels
01:35 Step 2: Her Order, and Only Hers
01:55 Bob Tries to Cancel Ada's Order
02:09 CheckoutSaga.cancelByCustomer
02:28 Step 3: Refund, Then Return the Stock
02:44 CheckoutSaga.finishCancellation
02:58 Step 4: CANCELLED, and the Event Fans Out
03:16 Ada's Cancel, Captured From the Running Stack
03:33 Inventory's Safety Net: OrderCancelled
03:56 Cancelling Safely
04:17 Thanks for Watching
```

## Tags

cancellation, refund, saga, recovery job, security, system design, e-commerce, microservices, software architecture, Jayasekhar Konduru, jk-boot-up

## Playlist

E-commerce System Design: Walkthrough, position 8 of 11.

## Files

| What | File |
| --- | --- |
| Video (04:53) | `video/a7-cancel-and-refund-explained.mp4` |
| Captions | `video/a7-cancel-and-refund-explained.srt` |
| Thumbnail | `docs/thumbnail.png` (1280×720) |

## Settings

Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; category Science & Technology; language English; captions from the `.srt`. Never announce a next video.

## Checks

- [x] title at most 100 characters (42)
- [x] description has no URL scheme and no angle brackets
- [x] description at most 5,000 characters (270)
- [x] tags at most 500 characters (137)
- [x] chapters start at 00:00, at least three (15)
- [ ] length 5 to 12 minutes (04:53)
- [ ] watched by the author: sound, captions against slides, thumbnail
