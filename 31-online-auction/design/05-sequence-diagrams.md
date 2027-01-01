# 05 Sequence diagrams

## Two bids at the same moment on two nodes

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--two-bids-at-the-same-moment-on-two-nodes.dark.svg">
  <img alt="Two bids at the same moment on two nodes diagram" src="diagrams/sequence-diagrams--two-bids-at-the-same-moment-on-two-nodes.light.svg">
</picture>

Node two gets the row as it is after the first commit. PostgreSQL reads a locked row again when the wait is over.

## The answer is lost

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-answer-is-lost.dark.svg">
  <img alt="The answer is lost diagram" src="diagrams/sequence-diagrams--the-answer-is-lost.light.svg">
</picture>

The key travels with the bid and is saved in the same row. So it does not matter which node gets the second call, or whether the first node still lives.

## The end and the payment

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-end-and-the-payment.dark.svg">
  <img alt="The end and the payment diagram" src="diagrams/sequence-diagrams--the-end-and-the-payment.light.svg">
</picture>

## A viewer joins

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-viewer-joins.dark.svg">
  <img alt="A viewer joins diagram" src="diagrams/sequence-diagrams--a-viewer-joins.light.svg">
</picture>

The hub subscribes **before** it reads. The other way round, a bid between the two would be missing until the next re-read.
