# 16 Interview guide

"Design a distributed cache" sounds like a data structure question and is really a question about failure. Most candidates draw a ring. Few say what happens in the two seconds after a node dies, or what a lost delete does. That is where this guide spends its time.

## Questions to ask at the beginning
| Question | Why it matters | Assume, if they say "you decide" |
|---|---|---|
| Is the data somewhere else too? | If yes, losing the cache costs time, not data. That decides copies, disks and consistency | Yes, in a database |
| How old may an answer be? | Seconds allow a near cache. "Never" means: do not cache | A few seconds |
| How many reads and writes, how large? | Sizes the cluster | 1 M reads and 10 k writes per second, 500 bytes |
| How much of the data is popular? | Decides the memory | A tenth of the keys get most reads |
| Who are the clients? | One language: a library. Many: a proxy | Our own services in one language |
| One region? | Between regions, deletes take 100 ms | Yes, one |

Say the most important sentence early: **"This is a cache, so I may lose any value at any time, but I must not serve wrong ones."** Everything later follows from it.

## A plan for 45 minutes
| Minutes | What | What you want to have said |
|---|---|---|
| 0–5 | Questions, the promise | Losing is cheap, wrong is expensive |
| 5–10 | Estimate | Memory decides the number of nodes, not requests |
| 10–18 | One node: map, eviction, expiry | Why LRU is not enough; expiry on read plus a timer |
| 18–26 | Many nodes: ring, client routing, copies | The copy sits on the next node, so failover moves nothing |
| 26–38 | Deep dive: stampede, invalidation, or failover | One of the three in full, with the race |
| 38–43 | Hot key, growth, monitoring | More nodes do not help one key |
| 43–45 | What you would do next | An honest weakness |

## The estimate, aloud
"100 million products, 500 bytes each, plus about 200 bytes of overhead: 700 bytes. I want the most popular 20 percent, 20 million: 14 GB. Two copies: 28 GB. With 6 GB per node for entries, and 15 percent of imbalance on a ring, that is 28 times 1.15 divided by 6, about 6 nodes.

Now requests. One million per second, 600 bytes each with the protocol: 600 MB per second. Six nodes would send 100 MB each, that is a full gigabit link, and each node would answer 170 thousand per second. That is too close. So here the requests decide, and I take 24: 42 thousand per second and 25 MB per second each, and losing one node costs 4 percent."

Then use the result: "At 95 percent hits, the database sees 50 thousand reads per second. That is still a lot. Two more points of hit ratio are worth more than two more nodes."

## The core trade-off
**Memory for safety.** The second copy costs half of the memory, and with it some points of hit ratio. What does it buy? Without a copy, the death of one of 24 nodes sends 4 percent of a million, 42 thousand reads per second, to a database that normally sees 50 thousand. It nearly doubles its load in one second. If the database can take that, drop the copy and enjoy the memory. If not, keep it. Say the number; that is the answer.

## Deep dives

### A popular key expires. What happens?
All requests of the next 30 ms miss and run the same query. Build it up in layers and say what each cannot do:
1. *Single-flight per process*: 100 processes still send 100 queries.
2. *A lease from the cache node*: one query in all. The others wait and ask again. If the loader dies, the lease ends after two seconds.
3. *Early refresh*: near the end each reader throws a die; one reloads in the background, and nobody waits. Rarely asked keys are not reloaded, because nobody throws.
4. *Different lives*: ±10 %, or a thousand keys that were loaded together expire together.
5. *A limit on loads*: when all else fails, refuse some instead of losing the database.

### How does a change get into the cache?
Delete, do not write: two deletes cannot be in a wrong order. After the commit, not before: otherwise a reader puts the old value back in between.
Then show the race that remains. A reader misses, reads the old row, and is slow. The writer commits and deletes. The reader stores the old value. *The lease solves it*: the delete ends the lease, and a value with a dead token is refused.
Then the crash between commit and delete. *A note in the same transaction* and a relay that repeats the delete. The two mechanisms are independent, and you need both.

### A node dies. Go through it second by second.
- 0 ms: requests to it time out after 150 ms and go to the copy. After five failures the circuit breaker saves the 150 ms.
- 1,000 ms: two voters have not heard it and agree on a map without it.
- About 1,300 ms: clients fetch the new map. The holder of the copy is the owner now. No data has moved.
- Then: the new owner sends copies to the next node, in the background.

"And if it was not dead, only cut off?" It hears no majority and stops answering after 800 ms, before the others need 1,000 ms to remove it. When it comes back it forgets everything, because deletes went to others meanwhile.

### Why not just LRU?
Because one report that reads every product once throws out everything that is popular. W-TinyLFU compares: is the new one asked for more often than the one that would go? In our measurement that is 78 against 72 percent hits. Then add the honest part: when popularity shifts quickly, LRU wins, 71.5 against 68.2.

## Questions that follow, and short answers
| Question | Answer |
|---|---|
| Why not `hash % n`? | From 10 to 11 nodes 91 % of the keys move, with a ring about 9 % |
| Why virtual nodes? | With one point per node the fullest holds 177 % of the average; with 160 points 115 % |
| Ring or slots? | A ring is computed from names; slots are a table that must be agreed on, but can be balanced by hand |
| One key gets 100,000 requests per second. Add nodes? | It does not help, one key is on one node. Keep it for a second inside each process |
| How do you expire keys? | Check on each read, so it is always right; a timer wheel gives the memory back |
| Can the copy answer reads all the time? | It can, if a few milliseconds of delay are fine. It gives twice the throughput per key, not more |
| What if two of three voters die? | The cache stops, the application uses the database within its limit. Five voters survive two |
| Why not put the map into etcd? | A good answer too, if it runs already. For one value that changes monthly I would not add three processes |
| Is this consistent? | No, and it does not need to be. Say how old a value can be in each case; see SPEC section 4 |
| How do you warm up a new region? | Start without traffic, copy popular keys from another region, then let users in slowly |
| Would you build this at work? | No. Redis or Valkey for the nodes. The client side, with leases, limits and the near cache, I would build or choose with care: that is where outages come from |

## Mistakes that cost points
- Drawing the ring and stopping there. The ring is the easy third.
- "We use write-through, so it is consistent." Two writers and a slow network, and it is not.
- Waiting for the copy on each set. Ask what is lost without it: one miss.
- Forgetting the absent: ids that do not exist go to the database each time.
- A lock without an end. The process that holds it dies, and the key is locked for ever.
- Treating a timeout as proof of death. A slow node may still answer other clients.
- Making the application depend on the cache. If it cannot start without it, it is a second database.

## If there are two minutes left
Name what is weak here: votes are kept in memory; the window of the eviction policy does not adapt; one password for all; no encryption. Then say which one you would fix next and why. For a cache with public data: the adaptive window, because it pays every day.
