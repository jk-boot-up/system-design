# 05 Sequence diagrams

## A scrape

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-scrape.dark.svg">
  <img alt="A scrape diagram" src="diagrams/sequence-diagrams--a-scrape.light.svg">
</picture>

If the target does not answer, the batch holds `up 0` and a stale marker for each series that was there before. So a graph ends at the outage and does not continue with an old value.

The record goes to the log before the sample goes to memory. In the other order a query could show a number that a crash then takes back. The force to the disk is not part of the path: if the process dies, nothing that was answered is lost, and if the whole machine dies, up to one second is.

## Cutting a block, and the three moments at which it may die

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--cutting-a-block-and-the-three-moments-at-which-i.dark.svg">
  <img alt="Cutting a block, and the three moments at which it may die diagram" src="diagrams/sequence-diagrams--cutting-a-block-and-the-three-moments-at-which-i.light.svg">
</picture>

There is no moment at which both the block and the log lack the two hours, and each leftover is recognised by its name or its number. That is why no step needs to be undone. Late samples are refused first, because one that arrives during the writing would be in neither place.

## A graph

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-graph.dark.svg">
  <img alt="A graph diagram" src="diagrams/sequence-diagrams--a-graph.light.svg">
</picture>

The place is taken before the work starts, so a dashboard with thirty graphs waits in line and the scrapes keep their share of the processor. The store chooses the resolution from the step and from the function: `rate` may read coarse blocks, because they keep the increase of a counter.

## An alert with a pager that is out of order

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--an-alert-with-a-pager-that-is-out-of-order.dark.svg">
  <img alt="An alert with a pager that is out of order diagram" src="diagrams/sequence-diagrams--an-alert-with-a-pager-that-is-out-of-order.light.svg">
</picture>

The router counts the message as told only after the pager said 200. If that answer is lost, the same key is sent again, and the pager can drop the second copy. The other order would lose a message when the router dies between the two steps, and a page that comes twice is the smaller harm.
