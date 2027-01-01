# Security design

## What is worth protecting

Where a person sleeps and when; money; and the rooms themselves, which can be blocked without paying.

## Who may do what

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/security-design--who-may-do-what.dark.svg">
  <img alt="Who may do what diagram" src="diagrams/security-design--who-may-do-what.light.svg">
</picture>

Tokens are signed with HMAC-SHA-256 and carry name, role and end of validity. The signature is checked in constant time before anything inside is read. In production the identity
provider would issue them, with a key pair instead of a shared secret; only the class `Tokens` would change.

## Threats and answers

| Threat | Answer | Checked by |
|---|---|---|
| Reading somebody else's reservation by guessing ids | Random UUIDs, and the owner is compared; a stranger gets the same 404 as for an id that does not exist | Test |
| A guest calls the staff endpoints | Role in the signed token; 403 | Test |
| Role changed inside a token | The signature no longer fits; 401 | Test |
| SQL injection | Values are always parameters. The only text put into SQL is a table name, compared with two constants | Code |
| Blocking a hotel with holds | Three open holds per guest, ten minutes each, five rooms at most. Many accounts are for the gateway: rate limits, a card check before the hold | Test for the limit |
| Paying another price | The client never sends a price. It is computed from `room_nights` and copied into the reservation | Code |
| Card data stolen | It never arrives: only the provider's token does, and it is not stored and not logged | Code |
| The same payment twice | One key per attempt; the provider answers a repetition from memory | Test |
| The race laboratory used in production | Without `HOTEL_DEV_MODE` the addresses do not exist; and it has its own tables | Configuration |
| Counters disclosed to competitors | Public answers show rooms left, not sold or overbooked. A hotel may prefer "only a few left" | Design |

## In the containers

The process runs as user 10001. In Kubernetes the root file system is read-only, no capability is kept, no privilege can be gained, and the network policy allows only the edge in, and the data
namespace, DNS and port 443 out. Compose publishes ports on `127.0.0.1` only. The passwords in `compose.yaml` are for this computer; the cluster reads them from a secret that is not in the repository.

## Logs and personal data

Logs contain ids and codes, no names and no tokens. Unexpected errors are logged in full but answered with "unexpected error". A guest who wants to be forgotten: replace `guest` in
`reservations`, `idempotency_keys`, `outbox` and `guest_messages` with a random value; the amounts must stay for the accounts.

## Not done here

Transport encryption ends at the ingress; inside, PostgreSQL and Redis would also use it. There is no audit log of what staff did, which a real hotel group would need. There is no rate limit in the service.
