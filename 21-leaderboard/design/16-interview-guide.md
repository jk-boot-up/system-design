# 16 Interview guide

## Questions to ask first

| Question | Why it changes the design | Assumed here |
|---|---|---|
| Best score, or a sum of points? | a maximum may be repeated, a sum may not | best score |
| How many players on one board? | below ten million one Redis is enough | 30 million in a season |
| Must every rank be exact? | exact ranks ask every shard | exact to 10,000, then within 1 % |
| What if two scores are equal? | decides what the sorting number contains | the earlier one is ahead |
| Which boards, and when do they start again? | names, time zones, closing | day, week, season in UTC |
| Do prizes depend on it? | then the end must be counted from the truth, once | medals |
| Can the client be trusted? | it cannot; how much effort is a cheat worth? | limit by time, moderators |
| How fresh? | allows caches | one second |

## A plan for 45 minutes

| Minutes | What |
|---|---|
| 0–5 | the questions above; write down three calls: hand in a score, head, my rank |
| 5–10 | the estimate below |
| 10–18 | the simple design: one table with an index. Show where it breaks: the rank |
| 18–28 | the sorted set, why it can count, ties in the number, two stores and the outbox |
| 28–38 | one deep dive of the interviewer's choice: shards, tail, failure, midnight, cheats |
| 38–43 | what fails and what then happens |
| 43–45 | what you left out and would do next |

## The estimate

- 10 million players a day × 5 rounds = 50 million scores a day. Divided by 86,400 seconds: **579 a second**, and five times that in the evening: **about 2,900**.
- Every player looks ten times a day at head, rank and neighbours: 300 million reads a day = **3,472 a second**, at peak **about 17,400**.
- Memory: 30 million (season) + 20 million (week) + 10 million (day) = 60 million entries. At about @@BYTES@@ bytes each, measured, that is **@@REDISGB@@ GB**.
- One write to a sorted set takes microseconds. So the number of players sets the number of Redis servers, and the durable writes set the limit for scores.

Say the conclusion aloud: "This is not a throughput problem. It is a counting problem, with a small durability problem next to it."

## The core trade-off

**Exact and fresh against cheap at any size.** One sorted set gives both until it is full. With shards, an exact rank costs a call to each of them. An estimate costs none and is wrong by a known amount. The good answer is not to choose one, but to see who needs what: the top wants exact numbers, the tail wants a quick and honest "about".

## Deep dives

**Why can a sorted set count, and an index cannot?**
Both find a player in log n steps. The index does not know how many entries it skipped on the way. A sorted set stores with every link how many places it jumps, so the sum along the search path is the rank. We measured counting in PostgreSQL with a million players: @@SQL100@@ ms at rank 100 and @@SQL990@@ ms at rank 990,000. The skip list needs about 1.6 microseconds anywhere.

**How do you break ties by time?**
Put the time into the number. The score goes into the upper 31 bits, and 2^22 − 1 minus the seconds since the start into the lower 22. Together 53 bits, exactly what a double can count. Mention the price: whole seconds, and boards of at most 48.5 days.

**Redis and the database disagree. What now?**
Name the moment: after the commit, before the write to Redis. A note in the same transaction survives it, and a relay delivers. The relay may die after applying and before deleting, so each change arrives at least once. That is harmless, because `ZADD GT` keeps the maximum. Say what would not be harmless: `ZINCRBY`.

**How do you shard?**
By player. A score touches one shard; heads are merged; ranks are added. By score looks attractive, since the head is in one shard, but in our measurement 48 % of the writes hit one shard of four and every third improvement had to move between two shards.

**How do you estimate a rank, and how wrong is it?**
Keep the keys at places 0, 1, 2 and then at places that grow by 2 %. A key between two of them is wrong by at most half the distance, so at most 1 % of the rank. With a million players this takes 2,040 numbers.

**What happens at midnight?**
Nothing. The board's name comes from the time of the score. One minute later one node writes the final places in one transaction, from PostgreSQL.

**How do you stop cheating?**
You make it dear, you do not stop it. The server signs a ticket when a round starts and compares score and time at the end. Doubtful scores wait for a person. For prizes, replay the recorded inputs of the few who enter the top.

## Follow-up questions

**A celebrity shares the board and a million people open it.** The head is the same for all. The edge keeps it for one second, each node for half a second. The shards see at most two reads a second per node.

**Show my rank among my friends.** Fetch the keys of up to a few hundred friends and sort them. No board per person: it would have to be updated by every friend's score.

**Redis is full. What happens?** It refuses writes, because eviction is off. Scores are still safe in PostgreSQL and wait in the outbox. With eviction on, whole boards would disappear without a sound.

**Can I read from Redis replicas?** For heads, yes. For ranks, the key and the count may come from two different moments; ask the same replica for both.

**Why no Kafka?** Nobody else listens, and the player wants to see their own score at once. With several consumers, or from about ten thousand scores a second on, a log in front makes sense, partitioned by player.

**Points add up. What changes?** Keep the total in PostgreSQL and send the new total. As long as totals only grow, that is a maximum again.

**Two players overtake each other while you ask the shards.** The answers come from slightly different moments, so a rank can be off by one for a moment. A snapshot over all shards would cost a lock on the whole board, and nobody would see the difference.

**Delete a player's data on request.** Rows in PostgreSQL by player id, the name in the shards, and a neutral name in the final places.

**How would you test this?** Compare with something simple. Random boards against a list that is sorted from scratch, the same test for Redis and for the skip list. Then break it on purpose: freeze a Redis, empty it in the middle of a filling, die between commit and delivery.

## Common mistakes

- `ORDER BY score LIMIT 10` and then "the rank works the same way". It does not; this is the whole question.
- Only Redis, and no answer to "and when it restarts?".
- An empty board after a restart, shown as if it were true.
- Adding a time fraction to the score without counting digits.
- `ZINCRBY` together with at-least-once delivery.
- A job that empties the board at midnight.
- Sharding by score without asking how scores are distributed.
- Trusting a time or a score from the client.
- Designing for ten thousand shards when the memory fits into two servers.
