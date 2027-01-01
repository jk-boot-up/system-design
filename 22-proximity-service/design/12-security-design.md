# Security and privacy

A position is the most telling thing a phone knows. This design starts from the question "what if this leaks?" and stores as little as possible.

## What is worth protecting

| Data | Harm if it leaks | What we do |
|---|---|---|
| Where a person is now | Stalking, burglary, violence | Two-sided consent, OFF by default, snapping before it leaves the node, 120 s of life |
| Where a person was | Home, religion, illness, affairs | Not stored at all |
| Where a person searched | Much the same | Not stored, not logged, not in cache keys |
| Who is a friend of whom | Social graph | Own database and user; never in answers to others |
| Places | None, they are public | Only owners can change them |

## Attacks and answers

| Attack | Answer | Shown by |
|---|---|---|
| A stranger watches somebody | Friends need both sides; channels are joined from the friend list and never from what the phone asks for | `FriendsIT`: a stranger hears nothing |
| A friend averages many positions | Snapping gives the same value every time | `PrivacyTest.averagingMany…` |
| A friend measures distances from three invented spots | Distances come from the snapped position too | `PrivacyTest.measuringTheDistance…` |
| A friend watches when the position jumps to the next cell | Works against snapping: at the moment of the jump the person is on the border of two cells. Reduced by the 10 m gate; not solved | Known limit |
| A late message brings back a hidden person | Epoch, checked inside Redis | `FriendsIT.aNodeThatHasNotHeard…` |
| "Is this user registered?" by asking for friendship | The answer is the same for unknown people | API |
| A phone sends 1,000 positions a second | The gate lets one through; connections and requests need a limit at the gateway | `FlowTest` |
| Large or broken messages | 1 KB limit, close with 4400 | `FriendsIT.strangersAndNonsense…` |
| Open connections without a sign-in | Closed after 5 s | the same test |
| Another website opens the WebSocket with the visitor's cookies | No cookies are used, and `FRIENDS_ORIGINS` lists who may connect | configuration |
| Somebody downloads all places by searching everywhere | At most 50 for each search; rate limit at the gateway; places are public anyway | API |
| An owner changes another's place | The owner is part of the `WHERE` | `PlacesIT` |
| SQL injection | Parameters only | code |
| Thousands of connections to fill a node | A limit for each node; the next one gets 503 before it costs memory. Who does not say who they are within the hello timeout is disconnected | `FriendsIT.aFullNodeRefusesPhonesInsteadOfFallingOver` |

## Tokens

`user.expiry.signature` with HMAC-SHA256, compared in constant time, valid for one hour. It stands in for a signed token of an identity provider. The secret must have 32 characters, otherwise the
service refuses to start: a default secret is an open door that nobody notices. The local compose file has a secret that is public, and `…_DEV_TOKENS=true`; both must never leave this computer.

A WebSocket is checked when it opens. A token that runs out later does not close the connection; a product should close it, at the latest after some hours.

## Logs and metrics

No log line has a position, and none has a search address, because access logs are off. Metrics have no user names. A trace, if you add one, must not record the query string of `/places/nearby`.
At the gateway the query string needs the same care: that is the place where positions usually leak.

## Containers and network

Not root (user 10001), read-only file system, no extra rights, default system call filter, no service account token. Pods talk to the data namespace and to DNS and to nothing else. TLS ends at the gateway; between
the nodes and Redis it should be switched on in production (`rediss://`), because positions pass there.

## What the law asks

In many countries a precise position is personal data with special protection. The design helps: consent by an explicit choice, the least data for the purpose, no storage, and an "off" that works at once. A person's
friendships and setting are the only things to export or delete.
