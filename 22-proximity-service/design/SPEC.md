# Specification

What the system promises, in rules that the tests check. The words "node" and "service" are explained in [the high-level design](01-high-level-design.md).

## 1. Purpose

Two questions that sound alike and are not:

1. **What is near me?** Cafés, pharmacies, parks. Public data, rarely changed, asked by everybody. *Places service.*
2. **Which of my friends are near me?** People who move all the time and trust us with where they are. *Friends service.*

## 2. Functional requirements

### Places

| Rule | Checked by |
|---|---|
| A search has a position, a radius from 1 m to 50 km, optionally a category, and a limit from 1 to 50. It returns the nearest places inside the circle, nearest one first | `IndexContractTest`, `PlacesIT` |
| The answer is exact: what a full scan of all places would return, no more and no less, at the poles and across the 180th meridian too | `IndexContractTest.isRightAnywhereOnTheGlobeAndForCirclesOfAnySize` |
| "Nearest *k*" searches up to 50 km without a radius from the caller | `nearestGivesTheSameListAsSortingTheWholeWorld` |
| Whoever asks for the count gets the number of all matches, not only of those returned | `theLimitKeepsTheNearestAndStillCountsAll` |
| An owner adds, changes and removes places. Only the owner may change a place | `PlacesIT` |
| The same request to add, sent again with the same `Idempotency-Key`, adds nothing and returns the same place | `theSameRequestSentTenTimesAtOnceMakesOnePlace` |
| A change names the version it is based on; an old version is refused | `aChangeBasedOnAnOldVersionIsRefusedAndARetryOfTheSameChangeIsNot` |
| A committed change is seen by all nodes after about a second; none is ever lost | `aSlowTransactionIsNotLostByTheHorizonAndIsLostByANaiveCursor` |

### Friends

| Rule | Checked by |
|---|---|
| Two people are friends when both have asked for it. One is enough to end it, and it ends at once on all nodes | `FriendsIT` |
| Sharing is OFF, APPROXIMATE (the middle of a cell of about 1 km) or EXACT; OFF until the person chooses | `sharingIsOffUntilSwitchedOnAndSwitchingItOffHidesAtOnce` |
| A connected person sees friends within 5 km appear, move and disappear; a friend disappears at 5.5 km, so that nobody blinks at the border | `ViewerTest` |
| Friends on different nodes see each other as if they were on one | `aFriendOnAnotherNodeIsSeenComingAndGoingAndAStrangerIsNot` |
| With APPROXIMATE, the exact position never leaves the node that received it | `anApproximatePositionLeavesTheNodeOnlySnapped` |
| After sharing is switched off, no late message brings the position back | `aNodeThatHasNotHeardOfTheNewSettingCannotPublishWithTheOldOne` |
| A person who has been silent for 120 seconds disappears | `aPositionWhoseMessageWasLostIsFoundByTheReconciler` |
| Whoever connects sees the latest positions at once, without waiting for the next movement | `whoConnectsLateSeesTheLatestPositionAtOnce` |

## 3. Quality requirements

| Property | Target | Measured here |
|---|---|---|
| Search, 99th percentile | 50 ms | 76 ms with both nodes at their limit of 2,552 searches a second: missed. See [results](../tests/performance/results.md) |
| From one phone to a friend's phone, 99th percentile | 500 ms | 15 ms with 990 phones, 963 ms with 1,892. See [results](../tests/performance/results.md) |
| New place visible on every node | 2 s | smoke test: found within the first questions |
| Searches while Redis or PostgreSQL does not answer | go on | `PlacesIT`, with both stores frozen |
| Lost positions | allowed: the next one comes soon; repaired within 15 s | `FriendsIT` |
| Kept positions | the latest one only, for 120 s, never on disk | schema `V1__friends.sql` |

## 4. What is left out, and why

- **Opening hours, ratings, text search.** They filter or sort a list of candidates and do not change how the candidates are found.
- **Travel time.** "Near" is the straight distance. Roads need a road graph, a different system.
- **History of movements.** It would be the most dangerous table of the company. Nobody needs it for "who is near now".
- **Sign-in.** A signed token stands in for an identity provider; `POST /api/v1/dev/token` gives one out and is switched off by default.
- **Friend search, blocking, reporting.** Needed in a product, not specific to positions.

## 5. The generated world

No outside data is used. `World` makes places from a fixed seed (22), the same ones on every computer. All names are invented. The regions are chosen to hurt:

| Region | Share | Why it is there |
|---|---:|---|
| Velmora | 39.4 % | A dense city: 12,002 places within 2 km of its centre in a world of 200,000 |
| Orsava, Brightmere, Calder Quay, Nembe Falls | 50 % | Ordinary cities on four continents |
| Tarnwick | 6 % | A town |
| Lantern Reach | 4 % | The 180th meridian runs through it |
| Frostholm | 0.5 % | Places all around the North Pole |
| Sahl Desert | 0.1 % | 200 places spread over an area hundreds of kilometres wide |

## 6. Terms

- **Cell**: a piece of the map with a number. Which shape the pieces have is the subject of [decision 0002](adr/0002-cells-on-a-curve.md).
- **Cover**: the set of cells that together contain a circle. It always contains a little more than the circle.
- **Candidate**: a place in the cover, whose distance has to be computed.
- **Horizon**: the oldest database transaction that is still running.
- **Epoch**: a number that grows with each change of a person's sharing setting.
- **Snapping**: replacing a position by the middle of its cell.

## 7. Limits of this implementation

- One index holds the whole world. The split into shards is described in [14](14-capacity-and-performance.md), not built.
- Distances assume a round Earth: up to about 0.5 % off, 25 m in 5 km.
- The number of friends is not limited by the service; a product would cap it at some hundreds, because each friend is a message.
- A person with two devices has one position: the newest of the two.
