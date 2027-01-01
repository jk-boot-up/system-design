# 0008 Exponential backoff with full jitter

## Context

A payment provider is down for ten seconds. A thousand tasks fail in the same instant and will be tried again.

## Options

The test `jitterBreaksUpTheCrowd` lets 1000 tasks fail together three times, with a base of 100 ms, and counts how many arrive in the busiest 10 milliseconds of their fourth attempt.

| Option | Busiest 10 ms | Cost |
|---|---|---|
| Fixed delay | 1000 | the provider is knocked over again as soon as it stands |
| Exponential, no jitter | 1000 | less often, but still all together |
| **Exponential, full jitter** | **34** | a single task may be tried again almost at once |
| Half fixed, half random | between the two | keeps a minimum distance, spreads less |

## Decision

The delay before the next attempt is a random time between zero and `min(cap, base × 2^(n−1))`, where n is the number of failed attempts. Base 1 s, cap 60 s and 3 attempts are the defaults; each task may set its own.

A handler can also say that trying again is useless (`FAILED_FOR_GOOD`). Bad input does not get better with time.

## Consequences

- The average wait is half of the ceiling. With base 1 s and cap 60 s, ten attempts have nine waits: (1 + 2 + 4 + 8 + 16 + 32 + 60 + 60 + 60) ÷ 2 = 121.5 s on average.
- The delay is only a time in the row (`available_at`). No worker waits, and a restart forgets nothing.
- A longer outage uses up all attempts. The run is then `FAILED`, and `POST /v1/runs/{id}/retry` continues it from the broken task.

## When to choose differently

If the target sends a `Retry-After`, obey it. If one target is behind most failures, a circuit breaker in the worker is better than any delay: it stops before trying.
