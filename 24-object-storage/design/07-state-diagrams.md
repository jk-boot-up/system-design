# States

## A blob

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-blob.dark.svg">
  <img alt="A blob diagram" src="diagrams/state-diagrams--a-blob.light.svg">
</picture>

The commit changes only blobs that are still `PENDING`. If the cleaner was faster, the commit fails and the client sends again; an object that points to deleted bytes cannot arise.

## A storage node

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-storage-node.dark.svg">
  <img alt="A storage node diagram" src="diagrams/state-diagrams--a-storage-node.light.svg">
</picture>

`DOWN` stops new data, `LOST` starts the rebuild. If three or more nodes are silent, nobody becomes `LOST`: this is a network failure, and a rebuild would load the rest without need. Draining is a separate mark, not a
state: a drained node is `UP`, serves reads, and gets nothing new.

## An upload in parts

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--an-upload-in-parts.dark.svg">
  <img alt="An upload in parts diagram" src="diagrams/state-diagrams--an-upload-in-parts.light.svg">
</picture>
