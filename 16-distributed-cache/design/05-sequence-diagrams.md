# 05 Sequences
Five moments in which the order of messages matters. Read each one with the question "what if this message never arrives?"

## Two processes miss the same key
The node is the only place where both processes meet, so the node decides who loads. If A dies during its query, its lease ends after two seconds and B gets the next one.
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--two-processes-miss-the-same-key.dark.svg">
  <img alt="Two processes miss the same key diagram" src="diagrams/sequence-diagrams--two-processes-miss-the-same-key.light.svg">
</picture>

## A slow reader meets a writer
The dangerous actor is not the writer but the reader that was paused between its query and its store.
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-slow-reader-meets-a-writer.dark.svg">
  <img alt="A slow reader meets a writer diagram" src="diagrams/sequence-diagrams--a-slow-reader-meets-a-writer.light.svg">
</picture>
Without the token, the last step would store the old price for ten minutes.

## The owner dies
Nothing is moved before reads go on: the node that had the copy is the new owner.
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-owner-dies.dark.svg">
  <img alt="The owner dies diagram" src="diagrams/sequence-diagrams--the-owner-dies.light.svg">
</picture>

## The process dies between commit and delete
The note is what survives the process. It is removed only after owner and copy have confirmed.
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-process-dies-between-commit-and-delete.dark.svg">
  <img alt="The process dies between commit and delete diagram" src="diagrams/sequence-diagrams--the-process-dies-between-commit-and-delete.light.svg">
</picture>

## A node joins
Requests are served all the time. A key that has not arrived yet is an ordinary miss, and a late entry never replaces a newer one.
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-node-joins.dark.svg">
  <img alt="A node joins diagram" src="diagrams/sequence-diagrams--a-node-joins.light.svg">
</picture>
