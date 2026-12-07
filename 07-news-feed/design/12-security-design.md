# 12 Security design
| Threat | Control | Residual risk |
|---|---|---|
| Reading or deleting others' data | bearer token; delete only your own post (404 otherwise, not 403, so ids are not probeable); feed is always the caller's | identity is a stand-in (dev token endpoint behind `feed.dev-tokens`): replace with OIDC/JWT |
| Follow-graph abuse (mass following, spam) | cap of 2 000 followed accounts (409); no self-follow | no rate limit per user: put project 02 in front |
| Oversized or hostile content | 1 000-character posts; stored as text, returned as JSON; **clients escape on render** | no moderation, reporting or blocking (open) |
| Cursor tampering | cursors are ids validated as numbers; reading below a forged cursor only shows posts the user is entitled to see anyway | – |
| Information leaks via ids | Snowflake ids reveal creation time and node id | acceptable; use opaque cursors if that matters |
| Cache poisoning | only the service writes Redis; Redis on the private network with auth | Redis compromise lets an attacker reorder or hide feeds, not read unauthorised bodies (bodies come from PostgreSQL) |
| Privacy | all posts are public to followers; no private accounts or blocks | open item |
