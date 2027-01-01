# Sequences

## A search

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-search.dark.svg">
  <img alt="A search diagram" src="diagrams/sequence-diagrams--a-search.light.svg">
</picture>

The counts in this picture are an illustration. The whole search has 400 ms; the ranking phase may use three quarters of what is left, so that time remains for the snippets.

## A hedge overtakes a stalled copy

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-hedge-overtakes-a-stalled-copy.dark.svg">
  <img alt="A hedge overtakes a stalled copy diagram" src="diagrams/sequence-diagrams--a-hedge-overtakes-a-stalled-copy.light.svg">
</picture>

The second call starts when the first has taken longer than 95 of 100 calls on the quickest copy. The first answer wins, and the other call is cancelled, so the slow leaf stops working for nobody.

## A change becomes searchable, exactly once

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-change-becomes-searchable-exactly-once.dark.svg">
  <img alt="A change becomes searchable, exactly once diagram" src="diagrams/sequence-diagrams--a-change-becomes-searchable-exactly-once.light.svg">
</picture>

The new page and the mark on the old one become visible by exchanging one reference. A search that is already running keeps the list with which it began.

## A leaf comes back after a crash

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-leaf-comes-back-after-a-crash.dark.svg">
  <img alt="A leaf comes back after a crash diagram" src="diagrams/sequence-diagrams--a-leaf-comes-back-after-a-crash.light.svg">
</picture>

The files on the disk tell the leaf how far it had come, and the log gives it the rest. It reports ready only when it has read everything and has searched for some seconds to warm up. If it comes back at the address of another leaf, calls for that one are refused with 421.
