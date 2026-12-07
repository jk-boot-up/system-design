# 0. The notification system: one API, a database queue, three channels

Length: about 7 minutes (about 900 words). Checked against: [HLD](../01-high-level-design.md), [11 diagrams](../11-system-module-service-diagrams.md), [09 API](../09-api-catalogue.md), `application.yml`, `tests/e2e/smoke.sh`.
Acronyms spelled out: API, SMS (short message service), SQL, HTTP, ID (I D).

## Scene 1: Opening (20 s)
**On screen:** title; an email, a text message and a phone alert leaving one box.
**Narration:** This video is presented by Jayasekhar Konduru. When your order ships, or your code is ready, something sends you a message. Behind it is a notification system. It must send each message once, even if callers retry. It must not lose one, even if a worker crashes. And it must respect what the user asked for. Let us see how.

## Scene 2: One request in (90 s)
**On screen:** THE REQUEST: `POST /api/v1/notifications`, header `Idempotency-Key: order-1001-shipped`, body `{"userId":"u-42","template":"order_shipped","params":{"orderId":"1001"}}`. THE RESULT: `202`, notification with one delivery per channel, each `PENDING`.
**Narration:** Here is the request. Another service says: send the order shipped template to user forty two, with the order number. It includes an idempotency key. [pause] Here is the result. The service answers two zero two, accepted. It has created one notification, and one delivery for each channel the user can receive, email, text message and push. Each delivery is pending. Nothing has been sent yet. Accepting and sending are separate.

## Scene 3: The queue is a table (90 s)
**On screen:** table `deliveries` with columns `status`, `attempts`, `next_attempt_at`, `locked_until`, rows PENDING, SENDING, SENT.
**Narration:** Where do pending deliveries wait? In a table in PostgreSQL. The notification and its deliveries are written in one transaction. So either everything is stored, or nothing. There is no second system that could disagree. [pause] The table is also the queue. Its status says where a delivery is. A time column says when it is next due. Quiet hours and retries use the same column.

## Scene 4: The dispatcher (80 s)
**On screen:** dispatcher loop: every 500 ms, claim up to 50 due rows; lease 60 s; send; mark SENT.
**Narration:** A dispatcher runs inside every service pod. Every half second it claims up to fifty due deliveries. Claiming marks them as sending, with a lease of sixty seconds. It sends each through the channel's provider, and records the result. [pause] Many pods can do this at once. A special locking clause makes them skip rows that another pod already holds. So no delivery is sent twice at the same time.

## Scene 5: Three outcomes (80 s)
**On screen:** SENT; retry later with backoff; DEAD after six attempts, listed for an operator; SUPPRESSED at accept time with a reason (`OPTED_OUT`, `RATE_LIMITED`, `CHANNEL_DISABLED`, `NO_ADDRESS`).
**Narration:** Every delivery ends in one of a few states. Sent. Or retried later, with a growing delay. Or dead, after six attempts, which an operator can see and requeue. [pause] Some are never sent at all. They are marked suppressed at accept time, with a reason: the user opted out, the hourly limit was reached, the channel is off, or there is no address.

## Scene 6: The end to end test (50 s)
**On screen:** smoke output: three channels delivered, replay of the same key answers `200` with `replayed: true`, opt-out suppresses, restart keeps state.
**Narration:** The test sends one notification and watches all three channels deliver. It repeats the same request, and gets the same notification back. It opts the user out, and sees the delivery suppressed. It restarts the service, and nothing is lost. It passes on the compose stack.

## Scene 7: What is honest (40 s)
**On screen:** red box "providers only log".
**Narration:** One thing is not real. The providers for email, text and push only write to the log. The contract they follow is real and tested. The adapters for real services need accounts, and are not written. So no real message has been delivered.

## Scene 8: Closing (15 s)
**Narration:** Accept in one transaction, send from a table, and say what is not real. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
