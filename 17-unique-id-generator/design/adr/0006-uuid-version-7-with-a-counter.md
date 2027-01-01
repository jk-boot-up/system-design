# 0006 UUID version 7 with a twelve-bit counter

## Context
Some callers cannot depend on a service, or want 128 bits because their data will be merged with foreign data. Version 7 puts 48 bits of milliseconds in
front, so it sorts by time. RFC 9562 leaves open what the 74 bits after the time contain.

## Options
| Option | What it costs |
|---|---|
| 74 random bits | Simplest. Identifiers of the same millisecond have no order, so two rows written one after the other can be listed the wrong way round |
| 12 bits of sub-millisecond time | Order down to 244 ns, if the clock is that fine; two calls in the same slot are again unordered, and the step back is not handled |
| **12-bit counter, then 62 random bits** | Strict order inside one process. 12 random bits fewer |
| Random number that grows by a random step | Strict order and all 74 bits in use, but 128-bit arithmetic under contention |

## Decision
A counter, begun at a random value from 0 to 2047 in every millisecond, so at least 2048 values are left. An overflow is carried into the time. Milliseconds
and counter are one 64-bit number, so a single atomic update keeps them in order, as with Snowflake.

How safe are 62 random bits? Two identifiers can collide only if they share the millisecond and the counter value. Suppose 1000 processes make one million
identifiers a second together: 1000 in each millisecond, spread over 2048 counter values, gives 1000² / 2 / 2048 ≈ 244 pairs a millisecond with an
equal counter. Each collides with probability 2⁻⁶² = 2.2 × 10⁻¹⁹. In a year of 3.2 × 10¹⁰ milliseconds that is 244 × 3.2 × 10¹⁰ × 2.2 × 10⁻¹⁹ ≈ 1.7 × 10⁻⁶: about
one duplicate in 600,000 years.

## Consequences
- No coordination, no window, no refusal. In the outage test this is the kind that goes on.
- The random source must be a strong one if the identifier shall not be guessable. For a batch it is asked once, for all bytes together.
- The time of creation is readable by anyone who sees the identifier.

## When to choose differently
If even the time of creation is a secret (medical records), use version 4 and accept its price in the index (decision 0008). PostgreSQL 18 has `uuidv7()` built
in: if every row is born in one database, let the database do it.
