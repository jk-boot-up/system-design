# 5. Protecting the node: tokens, frame limits, slow consumers

Length: about 7 minutes (about 850 words). Checked against: [ADR 0005](../adr/0005-tokens-in-query-string.md), [ADR 0006](../adr/0006-disconnect-slow-consumers.md), `realtime/TokenService.java`, `FrameLimiter`, `Hub.java`, `application.yml` (token-ttl 15 m, send-buffer-bytes 524288, send-timeout 5 s, max-message-chars 4000), SPEC N4 (20 frames a second, burst 40), [12 security](../12-security-design.md), [14](../14-capacity-and-performance.md).
Acronyms spelled out: HMAC (hash-based message authentication code), JWT (JSON Web Token), WebSocket, OIDC (OpenID Connect), HTTP, KiB.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. A connection stays open for hours. That makes it both useful and risky. Here are three protections: who may connect, how much they may say, and what to do with a client that cannot keep up.

## Scene 2: Who may connect (100 s)
**On screen:** `ws://host/ws?token=…`; token = signed with HMAC, lifetime 15 minutes; `chat.token-secret` required, 32 or more characters, no default. Bad token → `401`.
**Narration:** A connection needs a token. The token is signed with a secret, and lives fifteen minutes. The secret must be thirty two characters or more, and has no default on purpose. A bad token gets four zero one. [pause] In a real product the token would be a J W T from the company's identity provider. Here a small signed token stands in, so the service can run alone. A development endpoint mints tokens, and is off by default. Real authentication is not built.

## Scene 3: The token in the address (80 s)
**On screen:** warning box: "browsers cannot set headers on a WebSocket → token in the query string → access logs and proxies must not record query strings". Alternative: a one time ticket over HTTP, exchanged on connect.
**Narration:** A browser cannot add a header when it opens a WebSocket. So the token goes in the address. That is a known weak spot. Access logs and proxies must not record the query part of the address. A better production design is a one time ticket, requested over a normal call and exchanged at connect. It is written down as an alternative, and not built.

## Scene 4: How much they may say (100 s)
**On screen:** INPUT: 150 frames in one second from one connection. Bucket: 20 frames per second, burst 40. RESULT: first 40 accepted, then `error RATE_LIMITED`. Limits: message body 4,000 characters; frame 32 KiB; bad frames → `error`.
**Narration:** Here is the input. One connection sends one hundred fifty frames in a second. [pause] Each connection has a token bucket. Twenty frames a second, with a burst of forty. The first forty pass. The rest are answered with a rate limited error. A body may be four thousand characters, and a frame thirty two kibibytes. A malformed frame gets an error and does not close the connection. The test sends one hundred fifty rapid frames and sees the limit.

## Scene 5: The slow consumer (110 s)
**On screen:** INPUT: a client stops reading its socket. Hub outbound buffer fills: 512 KiB, or a send blocked for 5 seconds. RESULT: connection closed with `SESSION_NOT_RELIABLE`; the client reconnects and syncs from its last `seq`.
**Narration:** Here is the input. A phone on a bad network stops reading. The server keeps trying to send, and the data piles up in memory. Without a rule, one slow client can use memory the other connections need. [pause] Here is the result. When the buffer reaches five hundred twelve kibibytes, or a send is blocked for five seconds, the connection is closed. The client reconnects and syncs from the last sequence number it has. It loses nothing, because the database has every message. Dropping the connection is safe, exactly because the log is the source of truth.

## Scene 6: Shutdown (40 s)
**On screen:** "drain: 60 s grace; ingress must support WebSocket upgrades and idle timeouts over 120 s".
**Narration:** When a node is stopped, it drains for up to sixty seconds. And the ingress in front must allow WebSocket upgrades, and idle times above two minutes.

## Scene 7: Closing (15 s)
**Narration:** Check the token, limit the rate, and cut off whoever cannot keep up. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
