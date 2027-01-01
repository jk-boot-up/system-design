# Security

## What is worth protecting

| Thing | Why | Protection |
|---|---|---|
| Positions of people | They show home, work, doctor and lover | Pseudonyms that change daily, one hour of life, nothing in the database, two vehicles before a speed is shown |
| The truth of the traffic | Whoever fakes a jam moves other people's cars | Plausibility, one vehicle is not enough, limits per device at the gateway |
| Closures | A false one cuts a city in two | Operator's token, compared in constant time; every closure stays in the table |
| Processor time | One comparison costs as much as many routes | A bounded pool for searches, two comparisons at a time, limits on list lengths |

## Positions

The vehicle's name is hashed with a key and the day (HMAC-SHA256) before anything is stored. Without the key nobody can try out names; and with the day inside, Monday's trips cannot be tied to Tuesday's. The key comes from the operator's secret with
a prefix; in production it should be a secret of its own that is destroyed after a day.

A pseudonym is not anonymity. Whoever sees the raw positions of one day can find out where someone lives. Therefore the raw topic lives for one hour, only the matcher may read it, and phones should leave out
the first and last 200 metres of a trip.

## Fake jams

A handcart full of phones can look like a jam. What this code does: positions must be drivable, a road needs two different vehicles, and a vehicle's repeated reports do not multiply. What it does not do: it does not check that the vehicles are
real. That needs an attested app, one identity per device, and a check whether many "vehicles" always move together. Until then, a determined attacker with several identities wins; the harm is a detour.

## Doors

- Position, arrival and route calls have no login here. In production the gateway demands a token of the app for the first two and sets limits for all.
- The operator's calls need `Authorization: Bearer …`. Without a configured token they are refused, not open. A token under 16 characters stops the program at the start.
- Kafka and PostgreSQL speak without encryption inside the local network. In production: TLS, one Kafka user per role, and write rights only on that role's topics.
- `GET /api/v1/closures` and `/trips/accuracy` contain no personal data and are open.

## Input

All bodies are validated, unknown fields are refused, and lists have limits. Messages on the log are treated as input too: a damaged one is counted and skipped. All SQL uses parameters. The page writes
names with `textContent`, so a street called `<script>` would be a street.

## Containers

No root, no capabilities, read-only file system, no new privileges, memory limits. Ports are published on 127.0.0.1 only. The token in `compose.yaml` is for the local stack and says so.
