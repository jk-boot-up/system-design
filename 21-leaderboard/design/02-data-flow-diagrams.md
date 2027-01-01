# 02 Data flow diagrams

## Where a score travels

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--where-a-score-travels.dark.svg">
  <img alt="Where a score travels diagram" src="diagrams/data-flow-diagrams--where-a-score-travels.light.svg">
</picture>

A score is safe after step 4. Step 5 makes it visible at once. Step 6 delivers it again, and that is the delivery we rely on: step 5 may fail without anybody noticing.

## Where a question is answered

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--where-a-question-is-answered.dark.svg">
  <img alt="Where a question is answered diagram" src="diagrams/data-flow-diagrams--where-a-question-is-answered.light.svg">
</picture>

## What data each store holds

| Store | Holds | If it is lost |
|---|---|---|
| `submission` | every score that was ever handed in, with time and verdict | restore from backup; nothing else can replace it |
| `board_best` | the best per player and board, one number | can be computed from `submission` |
| `projection_outbox` | changes that Redis has not confirmed | one filling of the shards replaces it |
| Redis sorted sets | the order of the open boards | filled from `board_best` in seconds |
| Summary and head in memory | a few thousand numbers per board | taken again within five seconds |

Personal data: the player id is a pseudonym chosen by the game. No name, address or device enters this service.
