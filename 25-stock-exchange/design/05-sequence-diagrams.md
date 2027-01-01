# Sequences

## An order that trades at once

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--an-order-that-trades-at-once.dark.svg">
  <img alt="An order that trades at once diagram" src="diagrams/sequence-diagrams--an-order-that-trades-at-once.light.svg">
</picture>

Matching ends long before the two forced writes. That is why other orders are not held up by this one.

## The answer is lost, the member repeats

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-answer-is-lost-the-member-repeats.dark.svg">
  <img alt="The answer is lost, the member repeats diagram" src="diagrams/sequence-diagrams--the-answer-is-lost-the-member-repeats.light.svg">
</picture>

## The primary dies

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-primary-dies.dark.svg">
  <img alt="The primary dies diagram" src="diagrams/sequence-diagrams--the-primary-dies.light.svg">
</picture>

If engine-a had already stored the order and passed it on, the repeat is recognised. If not, it is a new order. Both are right.

## Only the line between the nodes breaks

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--only-the-line-between-the-nodes-breaks.dark.svg">
  <img alt="Only the line between the nodes breaks diagram" src="diagrams/sequence-diagrams--only-the-line-between-the-nodes-breaks.light.svg">
</picture>

If the two updates arrive in the other order, engine-b leads and engine-a is refused; then engine-a ends itself. The row allows no third result.

## The old primary returns with too much

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-old-primary-returns-with-too-much.dark.svg">
  <img alt="The old primary returns with too much diagram" src="diagrams/sequence-diagrams--the-old-primary-returns-with-too-much.light.svg">
</picture>

Command 1203 of engine-a was never confirmed to anybody, since nothing had confirmed it. Its sender got no answer and repeats it.
