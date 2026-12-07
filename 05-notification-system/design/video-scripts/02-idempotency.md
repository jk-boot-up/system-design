# 2. Idempotency keys

Length: about 5 minutes (about 650 words). Checked against: [ADR 0002](../adr/0002-idempotency-key.md), [09 API](../09-api-catalogue.md), `api/NotificationService.java`.
Acronyms spelled out: API, HTTP, SHA not used.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. A caller sends a request, and the network times out. Did the notification go out? The caller does not know. So it tries again. Without protection, the user gets two emails.

## Scene 2: Three outcomes of one rule (120 s)
**On screen:** INPUT 1: key `order-1001-shipped`, body A → RESULT `202`, new. INPUT 2: same key, same body A → RESULT `200`, `replayed: true`, same notification id. INPUT 3: same key, body B (different order number) → RESULT `422 IDEMPOTENCY_KEY_REUSED`.
**Narration:** The caller must send an idempotency key, between eight and one hundred twenty eight characters. Here is the first input: a new key. The result is two zero two, accepted. [pause] The second input: the same key and the same body, a retry. The result is two hundred, with replayed set to true, and the same notification. Nothing new is sent. [pause] The third input: the same key, but a different body. That is a mistake in the caller. The service does not guess. It answers four twenty two, key reused. Each key is bound to a hash of its request.

## Scene 3: Two callers at once (80 s)
**On screen:** two requests with one key at the same instant; unique index; `INSERT … ON CONFLICT DO NOTHING`; one winner, the other reads the winner.
**Narration:** What if the retry arrives while the first request is still running? The key is unique in the database. Both requests try to insert. One wins. The other finds the conflict, reads the winner's row, and returns it as a replay. No lock in the application is needed. The database decides.

## Scene 4: Why required (50 s)
**On screen:** missing header → `400 INVALID_IDEMPOTENCY_KEY`.
**Narration:** The key is not optional. A missing or malformed key gives a four hundred. Making it required means no caller can forget it, and no retry can ever send a second email by accident.

## Scene 5: What it does not do (50 s)
**On screen:** boundary: idempotent accept ≠ exactly-once delivery.
**Narration:** Be careful about what this guarantees. It makes accepting a request safe to repeat. It does not make delivery exactly once. That is a harder problem with the provider, and the next videos deal with it.

## Scene 6: Closing (15 s)
**Narration:** One key, one notification. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
