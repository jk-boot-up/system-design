# YouTube sheet: Checkout as a Saga: Reserve, Authorise, Commit, Capture, Confirm

Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for it.**

## Title

Checkout as a Saga: Reserve, Authorise, Commit, Capture, Confirm

## Description

A successful checkout in an e-commerce system, step by step: an idempotency key, a pending order, a stock reservation with one conditional update, a card authorisation, commit and capture saved as saga steps, and an order confirmed event written through the transactional outbox.

The full course, every part in one video: The E-commerce Platform: Full System Design Course.

Source code, diagrams and the animated walkthrough: github.com/jk-boot-up/system-design (e-commerce)

Chapters:

```
00:00 Introduction
00:30 The Scenario
00:52 The Words
01:23 What the Letters Stand For
01:44 Step 1: Ada Presses Place Order
02:05 Step 2: The Gateway Checks
02:23 Step 3: A PENDING Order and a Snapshot
02:41 Step 4: Reserve the Stock
02:59 JdbcStockRepository.tryReserve: one conditional update
03:20 Step 5: Authorise the Card Token
03:36 Step 6: Commit and Capture
03:55 SagaStep: where a checkout can stop and resume
04:12 Step 7: CONFIRMED, and an Event in the Outbox
04:31 Step 8: 201 Created
04:45 The Real Exchange, Captured From the Running Stack
05:18 What Makes It Safe
05:42 Thanks for Watching
```

## Tags

saga pattern, idempotency, transactional outbox, checkout, distributed transactions, system design, e-commerce, microservices, software architecture, Jayasekhar Konduru, jk-boot-up

## Playlist

E-commerce System Design: Walkthrough, position 4 of 11.

## Files

| What | File |
| --- | --- |
| Video (06:22) | `video/a3-checkout-explained.mp4` |
| Captions | `video/a3-checkout-explained.srt` |
| Thumbnail | `docs/thumbnail.png` (1280×720) |

## Settings

Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; category Science & Technology; language English; captions from the `.srt`. Never announce a next video.

## Checks

- [x] title at most 100 characters (64)
- [x] description has no URL scheme and no angle brackets
- [x] description at most 5,000 characters (279)
- [x] tags at most 500 characters (170)
- [x] chapters start at 00:00, at least three (17)
- [x] length 5 to 12 minutes (06:22)
- [ ] watched by the author: sound, captions against slides, thumbnail
