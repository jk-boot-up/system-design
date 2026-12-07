# 5. Fares, surge and straight-line estimates

Length: about 6 minutes (about 780 words). Checked against: [ADR 0005](../adr/0005-straight-line-estimates.md), `core/Pricing.java` (BASE 250, PER_KM 120, PER_MIN 30, MIN_FARE 500, MAX_SURGE 3.0, DETOUR 1.3, 30 km/h), [14 capacity](../14-capacity-and-performance.md). All worked numbers are computed from the constants and formulas in `Pricing`.
Acronyms spelled out: ETA (estimated time of arrival), API.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. A fare is a promise, and an arrival time is a promise. This version makes both, with simple rules, and states plainly where those rules are weak.

## Scene 2: Distance and time without a map (110 s)
**On screen:** INPUT: pickup and drop off 5.0 km apart in a straight line. Steps: road distance = straight line × 1.3 = 6.5 km; time = 6.5 ÷ 30 km/h = 13 minutes. RESULT: ETA 780 seconds.
**Narration:** There is no road network in this version. Here is the input. Two points, five kilometres apart in a straight line. [pause] Roads are longer than straight lines, so the distance is multiplied by one point three. That is six point five kilometres. The speed is always thirty kilometres an hour. Six point five over thirty is thirteen minutes. [pause] Here is the result. An estimated time of seven hundred eighty seconds.

## Scene 3: The fare (110 s)
**On screen:** INPUT: 6.5 km, 13 min, surge 1.0. Formula: `(250 + 120 × km + 30 × minutes) × surge`, minimum 500. RESULT: 250 + 780 + 390 = 1,420 cents. With surge 1.5: 2,130 cents.
**Narration:** The fare has a base of two hundred fifty cents, a hundred twenty cents for each kilometre, and thirty cents for each minute. With a surge multiplier on top, and a minimum of five hundred cents. [pause] Here is the input. Six point five kilometres, thirteen minutes, no surge. The result: two fifty, plus seven eighty, plus three ninety. Fourteen hundred twenty cents. [pause] With a surge of one point five, the fare is twenty one hundred thirty cents. The final fare equals the estimate. The rider is never surprised, but it is also not a real measurement.

## Scene 4: Surge (110 s)
**On screen:** INPUT: 8 open requests, 4 available drivers → ratio 2.0. Formula: `1 + 0.5 × (ratio − 1)`, rounded to 0.1, capped at 3.0. RESULT: 1.5. Table: ratio ≤ 1 → 1.0; ratio 5 or more → 3.0; no drivers → 3.0.
**Narration:** Surge raises the price when demand is higher than supply. Here is the input. Eight open requests, and four available drivers. The ratio is two. [pause] Each extra request per driver adds half a point. A ratio of two gives one point five. The number is rounded to one decimal, so riders see a stable value. It is capped at three. With no drivers at all, it is the cap. [pause] Surge also pulls drivers towards busy areas. Here it is only a price.

## Scene 5: What this does not do (70 s)
**On screen:** missing: road network, one-way streets, traffic, routing engine (OSRM, Valhalla). Not claimed: accurate ETAs or prices.
**Narration:** Be clear about the weaknesses. A river or a one way system can double the real distance. Traffic changes the time. The decision record says: not claimed, accurate arrival times or prices. A routing engine would fix both, and would replace only the distance function.

## Scene 6: Other open items (40 s)
**On screen:** push to drivers; live trip tracking; payment; ratings; pooling; batched matching; H3; load test.
**Narration:** The open list is long. Pushing offers to drivers. Live tracking. Payment. Ratings. Pooled rides. Batched matching. A better spatial index. And a load test of location updates.

## Scene 7: Closing (15 s)
**Narration:** Simple rules, worked out, and honest about their limits. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
