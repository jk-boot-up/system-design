# 0007 Public codes by a keyed permutation

## Context
An ordered identifier in a link tells strangers three things: when the object was made, how many are made in between two purchases, and what its neighbours
are called. The last invites trying them out.

## Options
| Option | What it costs |
|---|---|
| Show the identifier and rely on access checks | The checks are needed anyway, but volume and time stay visible |
| A second, random column with a unique index | Hides everything, even from someone with the key, because there is none. A second index, as large and as unordered as decision 0008 measures |
| Multiply and XOR with constants | Fast. Two or three known pairs are enough to find the constants |
| AES on the identifier filled up to 128 bits | Standard cipher, and the filling detects invented codes. 26 characters instead of 14 |
| **Feistel network over 64 bits with HMAC-SHA-256** | 14 characters, no table. The key must be kept, for ever |

## Decision
Eight rounds; each mixes one half of the number into the other through HMAC-SHA-256. The construction is reversible whatever the round function does, so
different identifiers can never get the same code. The text is a key letter and 13 characters of an alphabet without I, L, O and U. The letter allows a new key
while old links keep working.

## Consequences
- **The code hides, it does not authorise.** Every object still needs its access check.
- A mistyped code is a different, valid-looking code. It leads to "not found", because only a tiny part of all 2⁶³ identifiers exists.
- Whoever gets the key reads every code ever made with it. Decoding over HTTP needs the operator key for the same reason.
- Changing the key does not change old codes; they stay readable with the old key.

## When to choose differently
For a secret link that *is* the permission (reset a password, share a document), use at least 128 random bits, store a hash of them, and let them expire. If codes
must stay hidden even after the key has leaked, use the random column.
