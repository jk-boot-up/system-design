# 12 Security

## What is worth protecting
The cache holds copies of product data, which is public. The dangerous part is not reading but **writing**: whoever can store a value in the cache decides what every shopper sees, for example a price or a script in a description. Second comes availability: whoever can empty the cache can send all traffic to the database.

## Trust borders
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/security-design--trust-borders.dark.svg">
  <img alt="Trust borders diagram" src="diagrams/security-design--trust-borders.light.svg">
</picture>

| Border | Threat | Defence | In this repository |
|---|---|---|---|
| 1 | Requests for ids that do not exist, to get past the cache | The absence is cached for 30 s; ids are checked; at most 16 loads at a time | Yes, tested |
| 1 | Random ids, each only once | Each is a load, so only the limit helps, and a rate limit per client at the edge | Limit yes; rate limit belongs to the gateway, not built |
| 1 | Changing a product without permission | `X-Api-Key`, compared in constant time | Yes. A real shop would use tokens with a user behind them, and an audit log |
| 1 | Forcing slow paths with `?protection=none` | Refused outside of demo mode | Yes |
| 2 | A stranger in the network talks to a node | Password before any other command; network policy admits only the application and the nodes | Yes |
| 2 | Reading along on the wire | Encryption (TLS) | **No.** Use a service mesh, or put TLS into `RespServer` with an `SSLServerSocket`. Until then the password is visible in the network |
| 2 | "$2000000000": a huge length to exhaust the memory | Lengths are checked before memory is taken; 1 MB per value, 1,024 arguments | Yes, tested |
| 2 | Thousands of idle connections | 1,000 per node; 10 s to say the password | Yes. A trusted client may stay idle for ever |
| 2 | A key with a line end that forges a second command or reply | Keys have no control characters; error texts are cleaned; values have a length in front | Yes, tested |
| 3 | A false node votes or takes over keys | The same password | Weak: one password for everybody. Whoever has it can call `GOSSIP`. Client certificates per role would separate application and node |

## Collisions on purpose
An attacker who knows the hash can choose ids whose keys all fall on one node or one segment. Product ids are chosen by the shop, so this does not matter here. For keys that users can choose, add a secret to the hash, and accept that all clients need it.

## Secrets
| Secret | Local | Kubernetes |
|---|---|---|
| Password of the cache | A default in `compose.yaml`, marked as local | Secret `cache-secrets` |
| Database user, admin key | The same | Secret `catalog-secrets` |

Processes refuse to start without a password of at least 16 characters. To change the password, nodes would have to accept an old and a new one for a while; that is not built, so today a change means a short outage of the cache, which the application survives.

## Containers
Not root, a read-only file system, no Linux capabilities, no new privileges; the same in compose and in Kubernetes. `/cluster` and `/metrics` have no password: they show key names of hot products, so their port must stay inside.

## Personal data
None today. Before caching anything about a person: remember that a delete in the database must reach the cache, that a value lives up to 11 minutes in memory (66 in production), and that `HOTKEYS` shows key names. Never put an e-mail address or a session token into a key.
