# ADR 0006: Corrections come from a replay with the same rules and are switched in

## Context

Live counts are exact for what the stream could know. They miss late clicks and cannot see fraud across partitions, and one day a rule itself will be wrong. Bills need a correction that can be explained and undone.

## Options

| Option | What it gives | What it costs |
|---|---|---|
| Let late clicks change old minutes directly | simple | a "final" minute changes without a trace; fraud across partitions and wrong rules stay |
| A separate batch program (stream and batch side by side) | free choice of tools | two versions of each rule. Every difference might be a late click or a bug, and nobody can tell |
| Run the stream again into a second set of tables, then swap | one program | it still thinks in order: late stays late. It sees one partition at a time |
| A replay job with the shared rules, looking at all partitions, result beside the live rows | explains every difference; sees farms; can be undone | the job remembers every id of the range: about 19.4 bytes each. Two hours at 11,574 clicks a second are 83 million ids, about 1.6 GB for the fingerprints alone, and more while the tables grow |

## Decision

The last one. `Recount` uses the same `Adjudicator` as the stream. A test counts random logs both ways: without late clicks every minute of every ad is equal, and with them the difference is exactly the late clicks.

Results get a run id. `published_minute` points each minute to a run, and one transaction moves all minutes of a range. A run that changes the total by more than 20 % is held for a person.

A replay is allowed only for minutes that are final, and only one runs at a time.

## Consequences

- Before and after are kept for each run, for each ad. That is what one shows to an advertiser who asks.
- Published minutes hide the live rows. A click that arrives after the replay waits for the next run, and until then only the live table `click_rejected_minute` shows it as late; the report API does not.
- The raw log must cover the range. The job checks that and fails rather than count too few.
- The table of rows from old runs grows. Runs that are not in force can be deleted after the bill is paid; this is not built.

## When to choose differently

When a range no longer fits into one process (whole days, billions of clicks), run the same rules in Spark or Flink over files in object storage, first spread by click id and then by ad. When the correction must be visible as money, write bookings ("+3 clicks for hats") instead of new totals; accountants prefer that.
