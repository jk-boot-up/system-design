# Flows

## Where does a new letter hang?

This is the whole algorithm for typing. `left` is the letter before the cursor, or the start of the document. "Next" counts deleted letters too.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--where-does-a-new-letter-hang.dark.svg">
  <img alt="Where does a new letter hang? diagram" src="diagrams/flow-diagrams--where-does-a-new-letter-hang.light.svg">
</picture>

## Placing a letter that comes from somebody else

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--placing-a-letter-that-comes-from-somebody-else.dark.svg">
  <img alt="Placing a letter that comes from somebody else diagram" src="diagrams/flow-diagrams--placing-a-letter-that-comes-from-somebody-else.light.svg">
</picture>

## What the server does with a batch

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--what-the-server-does-with-a-batch.dark.svg">
  <img alt="What the server does with a batch diagram" src="diagrams/flow-diagrams--what-the-server-does-with-a-batch.light.svg">
</picture>

The replica changes only after the commit. So a failed transaction leaves nothing that would have to be taken back. If the commit did happen and only the answer was lost, the next batch finds the update in the log.
