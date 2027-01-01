# Sequences

Five journeys through the code. Under each one: what would go wrong if two of its steps changed places.

## A search

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-search.dark.svg">
  <img alt="A search diagram" src="diagrams/sequence-diagrams--a-search.light.svg">
</picture>

The index answers before anything leaves the process, and it returns ids with *versions*. The version is part of the cache key, so this node can never show a name that is older than what its index knows. If Redis does not answer within 100 ms,
the same step asks PostgreSQL for all 20 rows instead, and after three failures in a row Redis is left alone for a second. In a dense city the search stops after the circle of 100 m: 47 of 200,000 places are checked.

## A change that must not be lost

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-change-that-must-not-be-lost.dark.svg">
  <img alt="A change that must not be lost diagram" src="diagrams/sequence-diagrams--a-change-that-must-not-be-lost.light.svg">
</picture>

The node asks with the horizon it remembered, and gets the rows and the new horizon from *one* statement. Two statements would have two snapshots, and a row that commits between them could be skipped. Both changes arrive together, in
any order; for the index the order does not matter, because each row is a complete state.

## A friend moves

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-friend-moves.dark.svg">
  <img alt="A friend moves diagram" src="diagrams/sequence-diagrams--a-friend-moves.light.svg">
</picture>

Node 2 joins the channel *before* it reads the stored position. If it read first, a movement between the two steps would reach nobody here, and Mara would stand still on Ilo's map until her next message. The script stores and publishes in
one step for the same reason. What Ilo receives is the middle of her cell, 1,504 m away, although she is really 1,168 m away.

## Sharing is switched off while a position is on its way

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--sharing-is-switched-off-while-a-position-is-on-i.dark.svg">
  <img alt="Sharing is switched off while a position is on its way diagram" src="diagrams/sequence-diagrams--sharing-is-switched-off-while-a-position-is-on-i.light.svg">
</picture>

The race has two possible orders, and both end well. If node 1's script runs first, the position is stored and then removed by node 2. If it runs second, as in the picture, the older epoch is refused. Without the epoch the second order would
leave Mara visible for two minutes after she had been told "off". The answer 200 is sent only after the position is gone.

## A node stops

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-node-stops.dark.svg">
  <img alt="A node stops diagram" src="diagrams/sequence-diagrams--a-node-stops.light.svg">
</picture>

The reason code matters: a phone that only sees a broken connection cannot know whether to wait. The random wait matters more: 50,000 phones that come back in the same second would be 50,000 questions for friend lists to one database. The waiting
is the task of the app; this repository has the server side and a test that the code 1012 is sent (`FriendsIT.aStoppingNodeTellsThePhonesToConnectAgain`).
