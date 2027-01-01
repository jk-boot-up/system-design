# Security design

## What an identifier gives away
| Kind | Time of creation | Volume | Neighbours can be guessed |
|---|---|---|---|
| Snowflake | Yes, to the millisecond | Partly: two identifiers of one busy node show how much lies between | Yes: few candidates for each millisecond |
| UUID version 7 | Yes, to the millisecond | No | No: 62 random bits |
| Number series | No, but order | **Yes, exactly**: 1000 on Monday, 1400 on Tuesday | Yes: add one |
| Public code | No | No | No, without the key |

The first line of defence is never the identifier. Whoever asks for an object must be allowed to see it, whatever its name is. If the check is forgotten once, a guessable name
turns one mistake into the loss of the whole table; so names that strangers see should not be guessable *either*.

## Threats and answers
| Threat | Answer |
|---|---|
| A customer changes the number in a link and tries neighbours | Access check in the owning service; public codes in links |
| A competitor buys something every Monday and subtracts the numbers | Public codes, or a series only inside the company |
| Somebody decodes public codes through this service | `GET /v1/public-codes/{code}` needs the operator key, compared in constant time; the services that need it hold the key themselves |
| The code key leaks | Every code made with it can be read. New key letter for new codes; access checks still hold. If codes themselves were the secret, this is a breach |
| A caller uses up identifiers without end | Only services inside the network policy reach the nodes; a batch has at most 5000. A node that is kept busy delays its callers but cannot repeat identifiers |
| A caller invents series names to fill the memory | An unknown name leaves no allocator and no metric behind; only an operator creates series |
| Somebody sets the clock of a machine | At worst the node refuses. This is the main gain of the reserved window: whoever controls the time cannot create duplicates |
| Somebody writes to `worker_lease` | He can create duplicates. The database account is used by this service only, and nobody works in it by hand except by the runbook |
| The laboratory switch is on in production | The clock endpoint is off by default, and the Kubernetes files do not set it. With it, an attacker could stop nodes but not create duplicates |

## Randomness
The UUID generator uses `SecureRandom`, so the 62 bits cannot be predicted from earlier ones. The counter and the time in the same UUID can. A UUID of version 7 is
therefore a fine *name*, but for a secret (a session, a reset link) use at least 128 random bits.

## Secrets
Three: the database password, the operator key and the code keys. In Kubernetes they come from the secret `id-service-secrets`. The service refuses code keys under 32 bytes, and
an error message about a badly formed key never contains it. The values in `deploy/compose/compose.yaml` are for this computer only; the ports are bound to 127.0.0.1.

## The container
It runs as user 10001 with a read-only file system, without extra rights, and with all Linux capabilities dropped (Kubernetes files). It can reach the database and the name
service, nothing else.

## Personal data
An identifier is not a person, but a user's identifier that contains the moment of registration is personal data together with the user record. If that moment is
sensitive, choose UUID version 4 for users.
