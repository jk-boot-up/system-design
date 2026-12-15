# YouTube sheet: Notification Service in Go: Kafka, a RabbitMQ Work Queue and a Retry Ladder

Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for it.**

## Title

Notification Service in Go: Kafka, a RabbitMQ Work Queue and a Retry Ladder

## Description

The notification service of an e-commerce platform, written in Go: order events from Kafka become jobs on a RabbitMQ work queue, a sent log and a claim in Redis send each email once in practice, and a retry ladder made of delay queues.

The full course, every part in one video: The E-commerce Platform: Full System Design Course.

Source code, diagrams and the animated walkthrough: github.com/jk-boot-up/system-design (e-commerce)

Chapters:

```
00:00 Introduction
00:29 What It Does, and Does Not
00:57 What the Letters Stand For
01:14 Where It Sits
01:31 Why a Work Queue, Not Just Kafka
01:57 Worker.Handle: Check, Claim, Send, Record
02:32 The Retry Ladder
03:01 Exactly Once? No. Once, in Practice.
03:27 Thanks for Watching
```

## Tags

golang, rabbitmq, retry, email, idempotent consumer, system design, e-commerce, microservices, software architecture, Jayasekhar Konduru, jk-boot-up

## Playlist

E-commerce System Design: Services, position 8 of 11.

## Files

| What | File |
| --- | --- |
| Video (04:02) | `video/b8-notification-explained.mp4` |
| Captions | `video/b8-notification-explained.srt` |
| Thumbnail | `docs/thumbnail.png` (1280×720) |

## Settings

Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; category Science & Technology; language English; captions from the `.srt`. Never announce a next video.

## Checks

- [x] title at most 100 characters (75)
- [x] description has no URL scheme and no angle brackets
- [x] description at most 5,000 characters (235)
- [x] tags at most 500 characters (138)
- [x] chapters start at 00:00, at least three (9)
- [ ] length 5 to 12 minutes (04:02)
- [ ] watched by the author: sound, captions against slides, thumbnail
