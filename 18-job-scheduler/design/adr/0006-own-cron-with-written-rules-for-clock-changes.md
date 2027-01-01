# 0006 An own cron parser, with the rules for clock changes written down

## Context

"Every day at 02:30" has no meaning on the day on which 02:30 does not exist, and two meanings on the day on which it happens twice. Cron implementations differ here, and users find out once a year, at night.

## Options

| Option | What happens in Berlin on 28 March and 31 October 2027 with `30 2 * * *` | Cost |
|---|---|---|
| Everything in Coordinated Universal Time (UTC) | nothing special, but "nine o'clock" is at ten for half of the year | users calculate, and get it wrong |
| A library | depends on the library; often fires at 03:30, or not at all, or twice | a dependency whose rule we would have to test anyway |
| **Own parser, two kinds of jobs** | **fires at 03:00 when the clock jumps; fires once in autumn** | 197 lines and their tests |

## Decision

The hour field decides. If it allows all 24 hours, the job is an **interval job** and follows elapsed time: `*/30 * * * *` fires every 30 real minutes through both nights. Otherwise it is a **wall-clock job** and fires once per named time.
A named time that does not exist fires at the moment of the jump, and several of them become one. A named time that exists twice fires in the earlier pass.

Fields are bit masks, so finding the next minute is a shift and a count of zeros. The search is tested against the obvious slow method, one look at every minute, for 300 random expressions, and for one fire per local day over a year in six zones.

`POST /v1/schedules/preview` shows the next fire times with their offset before anybody relies on them.

## Consequences

- A daily job runs 365 times in a year, in every zone we test, including Lord Howe Island, where the clock moves by half an hour.
- Rules of time zones change by law. They come with the Java runtime, so the base image has to be updated. Fire times that are already stored are at most one period old and are not recalculated by an update.
- `0 */2 * * *` counts as a wall-clock job. Between 00:00 and 04:00 in the autumn night it therefore waits three real hours once.

## When to choose differently

If all jobs are for machines, allow UTC only and drop the whole subject.
