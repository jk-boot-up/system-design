# YouTube sheet: Payment Timeout: Handling an Unknown Outcome Safely

Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for it.**

## Title

Payment Timeout: Handling an Unknown Outcome Safely

## Description

A payment timeout means the outcome is unknown, not failed. This video shows how the checkout voids the authorisation, releases the stock, answers 504, and how a reconciler later asks the provider what really happened.

The full course, every part in one video: The E-commerce Platform: Full System Design Course.

Source code, diagrams and the animated walkthrough: github.com/jk-boot-up/system-design (e-commerce)

Chapters:

```
00:00 Introduction
00:28 The Scenario
00:43 The Words
01:04 What the Letters Stand For
01:17 Step 1: Ada Presses Place Order
01:34 Step 2: The Gateway Checks
01:45 Step 3: A PENDING Order and a Snapshot
02:01 Step 4: The Provider Does Not Answer
02:11 Step 5: Void to Be Safe, Release the Stock
02:29 CheckoutSaga: Unknown Is Not Declined
02:43 Step 6: 504, and You Were Not Charged
02:54 The Real Answer, Captured From the Running Stack
03:10 Step 7: The Reconciler Finds Out
03:33 PaymentService.reconcile: Ask, Then Settle
03:59 One Key per Order, for Every Provider Call
04:27 Safe Without Knowing
04:47 Thanks for Watching
```

## Tags

timeouts, payments, reconciliation, idempotency, distributed systems, system design, e-commerce, microservices, software architecture, Jayasekhar Konduru, jk-boot-up

## Playlist

E-commerce System Design: Walkthrough, position 7 of 11.

## Files

| What | File |
| --- | --- |
| Video (05:25) | `video/a6-payment-timeout-explained.mp4` |
| Captions | `video/a6-payment-timeout-explained.srt` |
| Thumbnail | `docs/thumbnail.png` (1280×720) |

## Settings

Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; category Science & Technology; language English; captions from the `.srt`. Never announce a next video.

## Checks

- [x] title at most 100 characters (51)
- [x] description has no URL scheme and no angle brackets
- [x] description at most 5,000 characters (218)
- [x] tags at most 500 characters (155)
- [x] chapters start at 00:00, at least three (17)
- [x] length 5 to 12 minutes (05:25)
- [ ] watched by the author: sound, captions against slides, thumbnail
