# Interview guide

## Questions to ask at the beginning

| Question | Why it matters | Answer used here |
|---|---|---|
| Do guests book a room or a room type? | Decides what is counted and locked | A type; the room is given at check-in |
| One chain or many hotels? | Size | 20,000 hotels, 3 million rooms |
| Is the stay paid at once? | Is a hold needed? | Yes, within ten minutes |
| Is overbooking wanted? | "Never more than the rooms" would be the wrong rule | Yes, by a percentage |
| May a search result be a little old? | Cache or not | Yes, 30 seconds |
| May the system say "sold out" in error? Or "booked" in error? | Shows which mistake is worse | A refusal is a pity; a double booking is a disaster |
| Who runs payments? | Unknown answers | An outside provider |

## A plan for 45 minutes

| Minutes | Do |
|---|---|
| 0–5 | Questions, and one sentence on what is hard: *many people, one row, slow payment* |
| 5–10 | The estimate below. Its result: writes are few |
| 10–18 | API and tables. Draw `room_nights` early, everything hangs on it |
| 18–25 | The picture: search with a cache, booking with the database |
| 25–38 | The core: race, all nights or none, hold, lost payment answer |
| 38–43 | Failures, growth, overbooking |
| 43–45 | What you left out, and what you would measure |

## The estimate

3 million rooms × 70 % occupied ÷ 3 nights per stay = **700,000 bookings a day**, 8 a second on average, about 40 at the peak. A hundred searches per booking:
70 million a day, 810 a second, about 4,000 at the peak. Each booking changes three nights twice (hold, then sale): 240 small updates a second at the peak.

Say it aloud: *one PostgreSQL does this. The problem is not size. It is being right about one row, and being quick in search.* Many candidates split into eight services at this point and then
spend the rest of the time repairing the consistency they gave away.

## The core trade-off

**Where do you check that a room is free?** The nearer the check is to the write, the safer. A cache is far away; a read in the same transaction is near but still not safe; a condition inside the update is
at the same place as the write. The price is waiting: all bookings of one night stand in one line. So the skill is to keep the line short by touching the night last and never waiting for a network inside the transaction.

## Deep dives

**Show me the race.** Five rooms, four taken. Alba and Boris both read 4. Both compute 5, both write 5. The counter is 5, which looks fine, and six people have a reservation. Note that a `CHECK` does not help: the
counter is too small, not too big. Run `./run.sh demo` to see it.

**Why not just count rooms? Will the stays really fit into the rooms?** Yes, if no night has more stays than rooms and nobody has a room number yet. Assign in order of arrival: a guest could only be left over if all rooms
are occupied that night, and then the night was above its count. If rooms are promised early, gaps appear and this is no longer true.

**Can two overlapping stays deadlock?** Only if they lock nights in different orders. All writers go by date. A single `UPDATE` over a range does not promise an order, so there is one statement per night, sent as a batch.

**Pessimistic or optimistic?** Optimistic is good when collisions are rare. In a hotel they are rare on most nights and constant on the few that matter, and that is where retries hurt. The conditional update has the
short lock and no retry. [Chapter 14](14-capacity-and-performance.md) has measured numbers for all three.

**The provider does not answer.** Not paid? Unknown. Keep the room, tell the guest "being checked", and later *close* the payment key at the provider. The answer is then final: charged, or never to be charged. Only
asking is not enough, because the charge can arrive one moment after the answer "no".

**The process dies between charge and commit.** The intention was committed before the charge, so the status is `PAYING`. Another node's reconciler settles it like a lost answer. One mechanism, two failures.

**How do you invalidate the cache?** Delete after the commit, and let every entry end after 30 seconds. Name the remaining race yourself: a slow reader can write an old value after the delete. It is harmless, since booking never reads the cache.

**Whose today?** The hotel's. Store dates for nights, instants for deadlines, and the zone's name for the hotel.

## Follow-up questions

| Question | Short answer |
|---|---|
| A guest wants to change the dates | One transaction: take the new nights, give back the old ones, in date order over both. Take first, so a refusal leaves the old stay alone |
| Two room types in one booking | The same, with nights sorted by type and then by date |
| "No arrival on Saturday for one night" | A rule table read inside the transaction; the pessimistic strategy is more comfortable |
| 100 times the traffic | Split by hotel; search in its own service on replicas and a search index |
| Two regions | One home region per hotel, where its nights are written. Search anywhere. Two writers for one night would bring the race back, with 80 ms between them |
| Other websites sell the same rooms | They get either a fixed share of rooms, or a hold on your side for each sale. Copies of the counter in two systems oversell |
| Why not Kafka in front of bookings? | The guest needs a yes or no now. A log per hotel would be right, but you would build request and answer on top of it |
| How do you test it? | Many threads and few rooms, then compare the counters with the reservations. The comparison finds errors nobody thought of |
| What if Redis is used as the lock? | A lock with a time limit can end while its holder is paused. The database must check anyway, so the lock adds only a failure |

## Common mistakes

- Reading the free rooms in one statement and writing in the next, "inside a transaction". `READ COMMITTED` does not prevent it.
- A transaction that is open during the payment.
- A timeout taken as "declined".
- One row per reservation and `COUNT(*)` with overlapping dates as the check: two transactions do not see each other's new rows.
- "Never more reservations than rooms" as a rule, when the hotel wants to overbook.
- UTC midnight as the change of day for every hotel.
- An hour on services, and not a minute on the row that everybody wants.
