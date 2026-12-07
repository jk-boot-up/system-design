# Implementation plan
| # | Item | Done when | Status |
|---|---|---|---|
| I1 | Schema, store (send, sync, read, summaries) | 40 concurrent sends gap-free | ✅ |
| I2 | Hub, fan-out, presence | cross-node delivery; presence expiry | ✅ |
| I3 | WebSocket protocol, limiter, errors | flood and bad-frame tests | ✅ |
| I4 | REST, tokens, access control | 401/403/404 matrix | ✅ |
| I5 | Compose, smoke, k8s, CI | smoke passes | ✅ (CI not run here) |
| I6 | OIDC, push for offline users, big groups | | ⏳ |
