# 02 Data flow

## From a target to the disk

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--from-a-target-to-the-disk.dark.svg">
  <img alt="From a target to the disk diagram" src="diagrams/data-flow-diagrams--from-a-target-to-the-disk.light.svg">
</picture>

At each step the data gets smaller and slower to change: about 56 bytes of text for a sample of the demo fleet, 11 in the log, 1 to 3 in a chunk. The log is the only step in which size does not matter, because it lives for three hours.

## From a question to a line

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--from-a-question-to-a-line.dark.svg">
  <img alt="From a question to a line diagram" src="diagrams/data-flow-diagrams--from-a-question-to-a-line.light.svg">
</picture>

A selector carries its *purpose* (`Want`): sum, count, highest, counter. A coarse block needs it to hand out the right one of its seven numbers; for raw samples it changes nothing, except that a count needs ones.

## From a condition to a person

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--from-a-condition-to-a-person.dark.svg">
  <img alt="From a condition to a person diagram" src="diagrams/data-flow-diagrams--from-a-condition-to-a-person.light.svg">
</picture>

## What crosses a border of trust

Text from targets is input from strangers. It is limited in size (32 MB after unpacking), in samples (`sampleLimit`) and in time (`timeout`), and the labels `job` and `instance` are always set by the server. A target that sends its own `job` finds it as `exported_job`.
