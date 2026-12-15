# YouTube sheet: Payment Declined: Saga Compensation in Practice

Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for it.**

## Title

Payment Declined: Saga Compensation in Practice

## Description

Saga compensation explained with a declined card: the reserved stock is released, the order is cancelled with a reason, every undo step is saved for recovery, and the customer gets a 402.

The full course, every part in one video: The E-commerce Platform: Full System Design Course.

Source code, diagrams and the animated walkthrough: github.com/jk-boot-up/system-design (e-commerce)

Chapters:

```
00:00 Introduction
00:27 The Scenario
00:43 The Words
01:00 What the Letters Stand For
01:13 Step 1: Ada Presses Place Order
01:30 Step 2: The Gateway Checks
01:41 Step 3: A PENDING Order and a Snapshot
01:57 Step 4: Stock Is Reserved
02:09 Step 5: The Provider Declines
02:19 Step 6: Compensate
02:39 CheckoutSaga.compensateBeforeCapture
02:59 Step 7: 402 Payment Required
03:11 The Real Answer, Captured From the Running Stack
03:27 OrderStatus: Only Legal Moves
03:58 What Compensation Means
04:16 Thanks for Watching
```

## Tags

saga compensation, payments, error handling, microservices, system design, e-commerce, software architecture, Jayasekhar Konduru, jk-boot-up

## Playlist

E-commerce System Design: Walkthrough, position 6 of 11.

## Files

| What | File |
| --- | --- |
| Video (04:52) | `video/a5-payment-declined-explained.mp4` |
| Captions | `video/a5-payment-declined-explained.srt` |
| Thumbnail | `docs/thumbnail.png` (1280×720) |

## Settings

Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; category Science & Technology; language English; captions from the `.srt`. Never announce a next video.

## Checks

- [x] title at most 100 characters (47)
- [x] description has no URL scheme and no angle brackets
- [x] description at most 5,000 characters (187)
- [x] tags at most 500 characters (132)
- [x] chapters start at 00:00, at least three (16)
- [ ] length 5 to 12 minutes (04:52)
- [ ] watched by the author: sound, captions against slides, thumbnail
