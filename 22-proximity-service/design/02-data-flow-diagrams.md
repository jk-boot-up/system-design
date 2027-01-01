# Data flow

Where each piece of data comes from, where it rests, and for how long.

## Places

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--places.dark.svg">
  <img alt="Places diagram" src="diagrams/data-flow-diagrams--places.light.svg">
</picture>

- The arrow from the table to the index is a *pull*. A node that was away for an hour asks from its old horizon and gets what it missed.
- The position of a person who searches goes no further than the node. It is not stored, not logged and not part of any cache key.
- A place exists in three copies: the row (truth), the entry in each index (at most about a second older), and the details in Redis (correct for their version for ever).

## Friends

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--friends.dark.svg">
  <img alt="Friends diagram" src="diagrams/data-flow-diagrams--friends.light.svg">
</picture>

- The exact position rests in one place only: the memory of the node that Mara is connected to, as long as she is connected.
- What leaves the node is already as coarse as she chose. Everything after `snap` could be public to her friends without harm.

## Lifetimes

| Data | Where | How long |
|---|---|---|
| Place | PostgreSQL | Until removed; then the row stays, marked as deleted |
| Details | Redis | 30 minutes, or until space is needed |
| Position of a friend | Redis | 120 seconds after the last one |
| Epoch after sharing is changed | Redis | 1 hour |
| Friendship, setting | PostgreSQL | Until changed |
| Position of a person who searches | Nowhere | The length of the request |
