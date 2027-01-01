# 07 State diagrams

## One minute of one ad

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--one-minute-of-one-ad.dark.svg">
  <img alt="One minute of one ad diagram" src="diagrams/state-diagrams--one-minute-of-one-ad.light.svg">
</picture>

The state is never stored as a word. "Final" is a comparison of the end of the minute with the lowest watermark, and "corrected" is a row in `published_minute`. A flag for each row would
have to be changed for every ad at every minute; the comparison costs nothing.

## A partition, seen by a worker

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-partition-seen-by-a-worker.dark.svg">
  <img alt="A partition, seen by a worker diagram" src="diagrams/state-diagrams--a-partition-seen-by-a-worker.light.svg">
</picture>

## A replay run

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-replay-run.dark.svg">
  <img alt="A replay run diagram" src="diagrams/state-diagrams--a-replay-run.light.svg">
</picture>

A run that is held stays held. Whoever has looked at it starts a new one with `--force`: the log may have received more late clicks in between, and the new run counts them too.
