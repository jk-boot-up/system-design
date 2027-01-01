# 07 States

## An entry in the W-TinyLFU policy
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--an-entry-in-the-w-tinylfu-policy.dark.svg">
  <img alt="An entry in the W-TinyLFU policy diagram" src="diagrams/state-diagrams--an-entry-in-the-w-tinylfu-policy.light.svg">
</picture>
An entry never goes from *protected* to the exit. It always gets a second stay on probation, where one more hit saves it.

## A key, as a caller sees it
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-key-as-a-caller-sees-it.dark.svg">
  <img alt="A key, as a caller sees it diagram" src="diagrams/state-diagrams--a-key-as-a-caller-sees-it.light.svg">
</picture>

## A node, as the cluster sees it
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-node-as-the-cluster-sees-it.dark.svg">
  <img alt="A node, as the cluster sees it diagram" src="diagrams/state-diagrams--a-node-as-the-cluster-sees-it.light.svg">
</picture>
*Fenced* comes 200 ms before anybody can vote for *Removed*. That gap is the whole safety argument: a node is silent before its keys belong to others.

## The circuit breaker of a client for one node
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--the-circuit-breaker-of-a-client-for-one-node.dark.svg">
  <img alt="The circuit breaker of a client for one node diagram" src="diagrams/state-diagrams--the-circuit-breaker-of-a-client-for-one-node.light.svg">
</picture>
