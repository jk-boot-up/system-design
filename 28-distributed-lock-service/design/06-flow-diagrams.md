# 06 Flows

## One turn of the loop

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--one-turn-of-the-loop.dark.svg">
  <img alt="One turn of the loop diagram" src="diagrams/flow-diagrams--one-turn-of-the-loop.light.svg">
</picture>

The order is the safety argument. What leaves *before* the sync is only what does not promise anything. Votes and confirmations leave *after* it.

## Acquire, inside the table

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--acquire-inside-the-table.dark.svg">
  <img alt="Acquire, inside the table diagram" src="diagrams/flow-diagrams--acquire-inside-the-table.light.svg">
</picture>

The question about the number stops a delayed copy. Think of an acquire that was sent twice because the first answer was slow: the client got the lock,
finished and released it, and then the late copy arrives. Without the check it would take the lock for a client that does not know about it.

## Should I vote for this candidate?

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--should-i-vote-for-this-candidate.dark.svg">
  <img alt="Should I vote for this candidate? diagram" src="diagrams/flow-diagrams--should-i-vote-for-this-candidate.light.svg">
</picture>

"At least as new" compares the term of the last entry first and the length only when the terms are equal. A longer log can be the worse one: a leader
that was cut off may have collected many entries that nobody confirmed.

## A follower whose log disagrees

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--a-follower-whose-log-disagrees.dark.svg">
  <img alt="A follower whose log disagrees diagram" src="diagrams/flow-diagrams--a-follower-whose-log-disagrees.light.svg">
</picture>
