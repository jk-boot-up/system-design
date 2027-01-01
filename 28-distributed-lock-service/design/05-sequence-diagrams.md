# 05 Sequences

## Take a lock

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--take-a-lock.dark.svg">
  <img alt="Take a lock diagram" src="diagrams/sequence-diagrams--take-a-lock.light.svg">
</picture>

## The leader dies before it can answer

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-leader-dies-before-it-can-answer.dark.svg">
  <img alt="The leader dies before it can answer diagram" src="diagrams/sequence-diagrams--the-leader-dies-before-it-can-answer.light.svg">
</picture>

If entry 42 had reached no other node, the next leader would never have heard of it. The repeated request would then be a new one, and the client would
get its token from that. Either way the client gets exactly one hold.

## A frozen client and the fence

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-frozen-client-and-the-fence.dark.svg">
  <img alt="A frozen client and the fence diagram" src="diagrams/sequence-diagrams--a-frozen-client-and-the-fence.light.svg">
</picture>

## Renewal at a leader that has been replaced

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--renewal-at-a-leader-that-has-been-replaced.dark.svg">
  <img alt="Renewal at a leader that has been replaced diagram" src="diagrams/sequence-diagrams--renewal-at-a-leader-that-has-been-replaced.light.svg">
</picture>

## Waiting without polling

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--waiting-without-polling.dark.svg">
  <img alt="Waiting without polling diagram" src="diagrams/sequence-diagrams--waiting-without-polling.light.svg">
</picture>

Release and grant are one entry. There is no moment in which the lock is free and a third client could slip in.
