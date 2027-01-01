# 06 Decisions, step by step

## Reading through the library
From left to right the steps get more expensive: memory of the process, one network trip, a query. Each question exists to avoid the next step. The limit of 16 loads is the last one; it protects the database when all the others have failed.
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--reading-through-the-library.dark.svg">
  <img alt="Reading through the library diagram" src="diagrams/flow-diagrams--reading-through-the-library.light.svg">
</picture>

## Making room
The loop runs under the lock of one segment after each write, until the segment fits again. Only a candidate that is asked for *more* often than the incumbent gets in; a tie keeps what is there.
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--making-room.dark.svg">
  <img alt="Making room diagram" src="diagrams/flow-diagrams--making-room.light.svg">
</picture>

## Voting on a map
Every "no" is safe: the proposer simply asks again a moment later. Only a wrong "yes" would do harm, so each doubt ends in "no".
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--voting-on-a-map.dark.svg">
  <img alt="Voting on a map diagram" src="diagrams/flow-diagrams--voting-on-a-map.light.svg">
</picture>
