# YouTube sheet: Event Fan-out with Kafka: Exactly-once Effects from At-least-once Delivery

Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for it.**

## Title

Event Fan-out with Kafka: Exactly-once Effects from At-least-once Delivery

## Description

Event fan-out explained: one order confirmed event read by the cart, notification, recommendation and analytics services, idempotent consumers that ignore duplicates, the trace carried through Kafka, and a dead-letter topic for unreadable events.

The full course, every part in one video: The E-commerce Platform: Full System Design Course.

Source code, diagrams and the animated walkthrough: github.com/jk-boot-up/system-design (e-commerce)

Chapters:

```
00:00 Introduction
00:30 The Scenario
00:48 The Words
01:15 What the Letters Stand For
01:26 Step 1: The Relay Publishes
01:44 Step 2: The Trace Travels Along
02:04 Step 3: Cart and Email
02:19 Step 4: Recommendations and Analytics
02:33 Step 5: Twice Must Mean Once
02:54 CartService.orderConfirmed: First Time Only
03:03 RedisProcessedEvents: SET NX With an Expiry
03:20 Step 6: Unreadable Events Are Parked
03:38 SearchConfiguration: Park the Unreadable, Retry the Rest
04:00 Fan-out Done Right
04:19 Thanks for Watching
```

## Tags

kafka, event driven architecture, idempotent consumer, dead letter queue, outbox, system design, e-commerce, microservices, software architecture, Jayasekhar Konduru, jk-boot-up

## Playlist

E-commerce System Design: Walkthrough, position 9 of 11.

## Files

| What | File |
| --- | --- |
| Video (04:55) | `video/a8-event-fan-out-explained.mp4` |
| Captions | `video/a8-event-fan-out-explained.srt` |
| Thumbnail | `docs/thumbnail.png` (1280×720) |

## Settings

Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; category Science & Technology; language English; captions from the `.srt`. Never announce a next video.

## Checks

- [x] title at most 100 characters (74)
- [x] description has no URL scheme and no angle brackets
- [x] description at most 5,000 characters (246)
- [x] tags at most 500 characters (167)
- [x] chapters start at 00:00, at least three (15)
- [ ] length 5 to 12 minutes (04:55)
- [ ] watched by the author: sound, captions against slides, thumbnail
