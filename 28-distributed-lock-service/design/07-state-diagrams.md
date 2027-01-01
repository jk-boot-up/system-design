# 07 States

## A node

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-node.dark.svg">
  <img alt="A node diagram" src="diagrams/state-diagrams--a-node.light.svg">
</picture>

`Probing` changes no terms. A node that was cut off for an hour asks and asks, and comes back with the term it left with.

## A lock

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-lock.dark.svg">
  <img alt="A lock diagram" src="diagrams/state-diagrams--a-lock.light.svg">
</picture>

There is no state "free" in memory: a free lock does not exist.

## A session, as the service sees it

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-session-as-the-service-sees-it.dark.svg">
  <img alt="A session, as the service sees it diagram" src="diagrams/state-diagrams--a-session-as-the-service-sees-it.light.svg">
</picture>

While it is `Ending`, renewals are refused although the session is still in the table. Otherwise a client could be told "renewed" a millisecond before its
locks are given away.

## A session, as the client sees it

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-session-as-the-client-sees-it.dark.svg">
  <img alt="A session, as the client sees it diagram" src="diagrams/state-diagrams--a-session-as-the-client-sees-it.light.svg">
</picture>

In `Doubtful` the client must act as if the lock were lost: `isAlive()` is false.
