# Interview guide

## Questions to ask before drawing anything

| Question | Why the answer matters | Assume, if they shrug |
|---|---|---|
| Which part: map, routes, traffic, or all? | Each fills an hour | All in outline, routes in depth |
| How many users, and how many navigate at once? | Traffic input depends on the second number | 1 billion a month, 20 million driving at the peak |
| Must routes know live traffic? How fresh? | It rules out the simplest fast algorithm | Yes, about a minute |
| How large is the area of one route? | City or continent changes the partitioning | Up to a continent |
| Cars only? | Turns, one-way streets, timetables | Cars |
| Offline use? | Then maps and searches live on the phone | No |

## A plan for 45 minutes

| Minutes | Do |
|---|---|
| 0–5 | Questions; write down the numbers |
| 5–10 | Estimate: routes per second, positions per second, size of the graph |
| 10–17 | Three systems in one picture: tiles, routes, traffic. Say that they meet only in the weights |
| 17–30 | Routes: why Dijkstra is too slow, what a hierarchy does, what traffic breaks, how the customizable one repairs it |
| 30–38 | Traffic: matching, two groupings, aggregation, freshness |
| 38–43 | Failures: what still works without traffic |
| 43–45 | What you would measure first, and what you left out |

## The estimate, aloud

"A billion users a month, a third of them on a day, each asks for one and a half routes: 500 million a day, about 6,000 a second on average and 20,000 at the peak. Twenty million cars send a position every two seconds, but batched every ten: ten million positions, two million requests a
second. So the *input* is a hundred times larger than the routes. The graph of the world has perhaps 500 million junctions and over a billion roads; at 20 to 30 bytes per road that is some 30 gigabytes, plus shortcuts. It fits into one large machine, but preparation and new
weights do not fit into a minute there, so we cut it into regions."

## The core trade-off

Prepare more, and questions become cheap; but everything prepared from weights is wrong when weights change. Draw the line: nothing prepared (Dijkstra), everything prepared (classic hierarchy), and the point between them,
where the *shape* is prepared and the *numbers* are filled in later. In this repository, for one city: {{DJ_US}} µs per question without preparation, {{CH_US}} µs with everything prepared but {{CH_BUILD}} ms per change, and {{CC_US}} µs with {{CC_NEW}} ms per change.

## Deep dives

**Why is A\* not enough?** Its estimate must never be too high, so it assumes the highest speed everywhere: 90 km/h as the crow flies. In a city with 30 km/h streets this is so optimistic that A* still looked at {{AS_J}} junctions against {{DJ_J}}. In a jam it gets worse,
because the truth moves even further from the estimate.

**Why may a hierarchy ignore small streets?** It does not ignore them; it has replaced each way through them by a shortcut whose time is exact. The result is the same as Dijkstra's, which the tests check on random trips with random weights.

**Where does the order come from?** From cuts. Junctions of a small set that separates two halves must be passed by every trip between the halves, so they are important. Bridges come out on top without anybody saying "bridge".

**How does a jam get noticed before cars leave it?** Partial observations: "18 metres of this road in 14 seconds" is enough. Waiting for a full crossing would delay the news by the length of the jam.

**Why two topics for traffic?** Matching needs order per vehicle; averages need all vehicles of a road. That is a repartition, and in the picture it should be visible.

**Tiles in advance or on demand?** Both. The far views are few, expensive and wanted by everybody. The near views are {{T16_N}} of {{T_ALL}} tiles in this city and mostly never looked at.

## Follow-up questions

**What does a long trip through many regions do?** Each region has its own small hierarchy, and above them lies one for the borders. The start's region and the end's region are asked in detail, the ones between only through their border-to-border times.

**Will everybody be sent onto the same detour?** Yes, if all get the single fastest answer, and the detour jams in turn. Show alternatives, spread drivers whose routes differ by a minute, and count the routes that were handed out as coming load. This repository does not do that.

**What if a road has no cars?** Then it has its usual speed. Silence is not a jam. A closed road also has no cars, which is why closures come from people or from the pattern "cars usually turn here and today nobody does".

**How do you test an arrival model?** Store the prediction with the trip and compare at the end. Split by length and hour, for an average hides that long trips are worse.

**What about consistency between nodes?** Two nodes may answer with weights a second apart. It is harmless as long as each answer is made from one snapshot.

**How would you make the first route after opening the app faster?** The search is under a millisecond already. Look at the network: a node near the user, one request for route and names, tiles from the delivery network.

## Common mistakes

- Talking about a database for the graph. The graph fits in memory, and a route touches it hundreds of times.
- Proposing the classic hierarchy and then adding live traffic without noticing the conflict.
- Averaging speeds of cars instead of dividing metres by time. Two cars at 36 and 4 km/h on the same road drive 7 km/h together, not 20.
- Using the nearest road for each position. Here that was right in 43.5 % of the cases.
- Putting traffic into the base tiles, so that no cache is of use.
- Making routes fail when traffic is missing.
- Forgetting that positions are people.
