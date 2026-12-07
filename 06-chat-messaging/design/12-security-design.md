# 12 Security design
| Threat | Control | Residual risk |
|---|---|---|
| Impersonation | signed, expiring bearer token on REST and on the WebSocket (`?token=`, ADR 0005); tokens minted by a development endpoint only when `chat.dev-tokens` is on | the shipped identity is a stand-in: replace with OIDC/JWT from the identity provider; a token in a URL can leak into logs (log scrubbing at the load balancer) |
| Reading or writing a conversation you are not in | membership checked on every read and write (`NOT_A_MEMBER`) | – |
| Message flooding | per-connection token bucket 20/s (burst 40); 4 000-character messages; 32 KiB frames | one user with many connections: add a per-user limit (use project 02) |
| Slow-consumer attack | bounded send buffer; disconnect on overflow | – |
| Cross-site WebSocket hijacking | allowed origins should be set at the edge; the token is not a cookie, so ambient credentials do not apply | check `Origin` for browser clients (open) |
| Injection and XSS | bodies stored as text and returned as JSON; **clients must escape when rendering** | – |
| Privacy | messages stored in clear; no end-to-end encryption (open); retention policy not defined | operators can read messages |
| Abuse (spam, harassment) | not covered: blocking, reporting, moderation are open items | – |
