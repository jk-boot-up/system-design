# Security

## What is worth protecting

1. Money and shares: nobody may make them, or spend those of another.
2. The order of commands: nobody may get in front without being first.
3. Secrets of members: who has which order, who traded with whom.
4. Trading itself: nobody may be able to stop it.
5. The history: nobody may change what happened.

## Who could do harm, and what stops them

| Threat | Protection | Where |
|---|---|---|
| A member orders for another account | HTTP: the account comes from the signed token, never from the request. Binary: a connection belongs to one account; other commands close it | `OrdersController`, `OrderServer.allowed` |
| A member makes money | Deposits need an operator token. The order port refuses them for role 1 | `Auth.operator`, same |
| A member looks for orders of others | An order of somebody else is answered like one that does not exist | `MatchingEngine.ownedSlot`, `Projection.order` |
| A member learns who the other side was | Trades in private reports have the other account and order removed; public trades have no owner | `OrderServer.report`, `MarketController` |
| A forged or changed token | HMAC-SHA-256 over account, role and end time; compared in constant time; one algorithm only | `Tokens` |
| A stranger reaches the order port | Greeting with HMAC over a time stamp; network policy; not published outside | `Hello`, `networkpolicy.yaml` |
| A recorded greeting is used again | It is accepted for 30 seconds only. Inside that time a recording could still be replayed; the line itself must be encrypted in production | `Hello.decode` |
| A flood of orders | 32 commands for each connection and turn; then TCP slows the sender | `Session.TURN` |
| A client that never reads | Its report buffer fills and it is cut off. Feeds cost a number only | `Session.offer` |
| Too many live streams | 500 for each gateway | `MarketController` |
| A typing error with a huge effect | Price band, largest quantity, largest value, halt after a fast move | `Rules` |
| A wash trade with oneself to fake activity | An account cannot trade with itself. Two accounts of one person need surveillance, see below | `MatchingEngine.match` |
| A script in the web page | Content security policy without inline scripts; texts are set as text, never as HTML | `SecurityHeaders`, `app.js` |
| A changed journal | A checksum finds accidents. It does not find a person who recomputes it. Copies on two machines and daily archives with limited access do | operations |
| A stolen container | No root, read-only file system, no Linux capabilities, no service account token | Compose, manifests |

## Secrets

| Secret | Who has it | Local value |
|---|---|---|
| `EXCHANGE_SECRET` | engines and gateways | in `compose.yaml`, only for local use |
| `EXCHANGE_TOKEN_SECRET` | gateways | the same |
| Database password | engines and gateways | `exchange` |

Both programs refuse to start with a secret below 32 characters, and the gateway refuses two equal ones. In Kubernetes they come from a secret that the platform creates.

## What is simplified here

- Tokens come from `/dev/token`. A real exchange uses an identity provider, short-lived tokens and a second factor for operators. The switch `EXCHANGE_DEV_TOKENS` is off by default.
- Lines between the services are not encrypted. In production the order and replication ports go through mutual TLS or an encrypted network, which also fixes the replay window above.
- One secret for all machines. Separate keys for each gateway would make it possible to lock out a single one.
- Operators act alone. Deposits above some value should need two people.

## Watching the market

The event file is the evidence for surveillance: who places and cancels large orders without trading, who trades always with the same partner, who cancels right before a trade. Such a program is one
more reader of the feed. It is not part of this repository.
