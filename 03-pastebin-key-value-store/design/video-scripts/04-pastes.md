# 4. Paste ids, delete tokens and expiry

Length: about 6 minutes (about 780 words). Checked against: [ADR 0004](../adr/0004-paste-ids-and-tokens.md), `paste-service` (`PasteService`, `PasteController`, `BodySizeFilter`, `application.yml`), [09 API](../09-api-catalogue.md).
Acronyms spelled out: SHA (Secure Hash Algorithm), CSP (Content Security Policy), TTL (time to live), KiB (kibibyte), XSS (cross-site scripting).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. For a paste, the link is the only lock. So the link must be hard to guess, deleting must need proof, and the stored text must never be able to attack anyone.

## Scene 2: The id (100 s)
**On screen:** INPUT: 12 characters from 62, from `SecureRandom`. RESULT: about 3.2 × 10²¹ ids; chance of any collision among a billion live pastes about 1 in 6,000. Crossed out: sequential ids, "enumerable".
**Narration:** The id has twelve characters, from sixty two possible, chosen by a secure random generator. That is about three times ten to the twenty first power. Among a billion live pastes, the chance of any collision is about one in six thousand. [pause] Sequential ids would be easy to count through, and every paste would be found. These cannot be enumerated.

## Scene 3: Delete needs a token (80 s)
**On screen:** THE REQUEST: `DELETE /api/v1/pastes/{id}` with `Authorization: Bearer <token>`. THE RESULT: `204`; wrong token `403 TOKEN_INVALID`; missing header `401`.
**Narration:** The creation response carries a random two hundred fifty six bit token, shown once. Only its S H A two fifty six hash is stored, and it is compared in constant time. [pause] Delete with the right token gives two zero four. A wrong token gives four zero three. No header gives four zero one. A lost token cannot be recovered.

## Scene 4: Raw output cannot attack (80 s)
**On screen:** `GET /api/v1/pastes/{id}/raw` headers: `Content-Type: text/plain`, `X-Content-Type-Options: nosniff`, `Content-Security-Policy: sandbox`; cache 30 s. A stored `<script>` shown inert.
**Narration:** A paste may hold anything, including a script tag. The raw endpoint answers as plain text, tells the browser not to guess the type, and adds a sandbox content security policy. The stored script can never run in the service's own origin. That closes the cross site scripting door.

## Scene 5: Size and expiry (70 s)
**On screen:** limits: 512 KiB per paste; expiry 60 seconds to 365 days, default 7 days; errors `413 CONTENT_TOO_LARGE`, `400 INVALID_EXPIRY`.
**Narration:** A paste may be at most five hundred twelve kibibytes. Bigger gives four thirteen. The expiry is from sixty seconds to a year, and the default is seven days. The expiry becomes the time to live in the store. After it, the answer is four zero four, the same as for a paste that never existed, or one that was deleted.

## Scene 6: Talking to the store (50 s)
**On screen:** failover client: node 1 fails → node 2; `kv-timeout: 1500 ms`; `503 STORE_UNAVAILABLE`.
**Narration:** The paste service talks to the store through a failover client. If a node does not answer, in one and a half seconds, it tries another. If none can, the answer is five zero three. Pastes are never half stored.

## Scene 7: Closing (15 s)
**Narration:** An unguessable link, a token to delete, and output that cannot bite. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
