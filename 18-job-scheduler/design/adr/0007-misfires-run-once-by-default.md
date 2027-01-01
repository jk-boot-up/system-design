# 0007 After an outage, run once by default

## Context

The scheduler was away from 01:00 to 05:20. An hourly job missed five fire times. There is no single right answer to what should happen now.

## Options

| Policy | Runs after the outage | Right for | Wrong for |
|---|---|---|---|
| **`FIRE_ONCE`** (default) | one, for 05:00 | "bring the search index up to date" | jobs that process exactly their own hour |
| `FIRE_ALL` | five, each with its own planned time | "write the report of hour H" | expensive jobs: all of them start at once |
| `SKIP` | none; the next is at 06:00 | "send the nine o'clock reminder" | anything that must not be left out |

## Decision

The job's owner chooses, and `FIRE_ONCE` is the default, because most scheduled jobs look at the current state and not at a period. A fire time counts as missed when it is later than a grace time of 5 seconds; without that, a short pause of the garbage collector would
already be an outage. `FIRE_ALL` is limited to `maxCatchUp` runs (24 by default, at most 100) and keeps the newest.

What was dropped is written down as one run with the state `SKIPPED` and a reason: "missed 4 fire time(s), policy FIRE_ONCE". Silence would look like a fault.

A pause is not an outage: `resume` continues with the next time and makes up for nothing.

## Consequences

- The planner is a pure function of schedule, planned time and current time. A node that takes over a shard decides exactly as the dead one would have.
- `FIRE_ALL` together with `allowOverlap: false` is refused when the job is defined, because all runs but one would be skipped.
- A run knows its planned time (`scheduledFor`), and handlers should use that and not the current time. It is the only way to write the report for the right hour.

## When to choose differently

In a data platform, where each run fills one partition, `FIRE_ALL` with a high limit would be the better default.
