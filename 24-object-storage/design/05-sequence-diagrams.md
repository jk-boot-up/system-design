# Sequences

## Put an object

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--put-an-object.dark.svg">
  <img alt="Put an object diagram" src="diagrams/sequence-diagrams--put-an-object.light.svg">
</picture>

The client gets its answer after the commit. If it does not arrive, the client sends the request again; the second object simply replaces the first.

## Read with one node down

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--read-with-one-node-down.dark.svg">
  <img alt="Read with one node down diagram" src="diagrams/sequence-diagrams--read-with-one-node-down.light.svg">
</picture>

After the first failure the gateway doubts the node for 3 seconds. The next reads ask the parity node at once.

## Rebuild a lost node

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--rebuild-a-lost-node.dark.svg">
  <img alt="Rebuild a lost node diagram" src="diagrams/sequence-diagrams--rebuild-a-lost-node.light.svg">
</picture>

If the maintenance dies after the write and before the last step, the claim ends after 60 seconds and another one repeats the task. The extra shard is removed by the audit.

## Two creators of one key

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--two-creators-of-one-key.dark.svg">
  <img alt="Two creators of one key diagram" src="diagrams/sequence-diagrams--two-creators-of-one-key.light.svg">
</picture>

Both clients uploaded their bytes. The loser's blob is marked for deletion at once.
