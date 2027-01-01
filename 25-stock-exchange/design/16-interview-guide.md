# Interview guide

"Design a stock exchange." How to lead the conversation, which numbers to give, and what follow-up questions are after.

## 1. Questions to ask first

| Question | Why it matters | Assume if nobody answers |
|---|---|---|
| One market or many? How many instruments? | Memory and cutting | One market, a few thousand |
| Which order types? | Limit and cancel are the heart; the rest is detail | Limit, market, cancel |
| How many orders a second, at the peak? | One thread is enough, or not | 100,000 |
| Which latency, and for which share of orders? | Disk, network, language | 99% below a few milliseconds |
| May a confirmed order ever be lost? | Decides the whole replication | Never |
| How long may trading stop when a machine dies? | Standby or restart | A few seconds |
| Do we check money before the order, or does a broker? | A shared account ties all books together | We check |
| Who sees the prices, and how quickly? | Distribution is its own problem | Everybody, a tenth of a second |

Say aloud what you leave out: clearing, opening auctions, surveillance.

## 2. A plan for 45 minutes

| Minutes | What |
|---|---|
| 0–5 | Questions, and two sentences about what an order book is |
| 5–10 | Estimate: 100 million commands a day, 3,500 a second on average, 100,000 at the peak, 64 bytes each |
| 10–18 | The path of one order: door, sequencer, risk, match, journal, standby, answer. Draw it |
| 18–25 | The book: levels, queues, an index by order id. The cost of each operation |
| 25–33 | Why one thread. Why commands and not events. When the answer may leave |
| 33–40 | Failure: who leads? The two silent cases. The line that breaks |
| 40–45 | Market data, and what changes at ten times the load |

If time is short, leave out market data, never failure.

## 3. The estimate, as one would say it

"Two hundred firms, half a million messages each, is a hundred million a day. Over eight hours that is three and a half thousand a second. At news everybody is awake, so I plan for thirty times that,
a hundred thousand. A command fits into 64 bytes, so the peak is about 6 megabytes a second. That is nothing for a disk, if I write in batches. A hundred thousand separate forced
writes a second would be impossible. So: batches."

The estimate leads to the design. Six megabytes say: one machine. Forced writes say: group commit. That is what an estimate is for.

## 4. The core trade-off

**When may I tell the member that the order is accepted?**

| Say it after | Latency | What can be lost |
|---|---|---|
| matching in memory | microseconds | everything since the last write |
| it is on my disk | one forced write | everything, if this machine burns |
| it is in the standby's memory | one trip | orders of the last moment, if both lose power |
| **it is on both disks** | the longer of two forced writes, and one trip | nothing, unless both are destroyed |

This system takes the last line: about 3.9 ms at the median here. The matching itself takes 8 µs in the calm system and 0.16 µs in a benchmark. A good answer names the line, the price and who decides it: the business, not the programmer.

## 5. Deep dives

**What does the book look like in memory?** For each side and price, a queue. I need four operations: best price, append, remove from the front, remove from the middle by order id. A linked list inside each
level gives the last two in constant time, when a hash table leads from the id to the entry. For the best price: a tree of levels, or, when prices are bounded, an array with a bitmap. Cancels are
more frequent than trades, so the removal from the middle matters most.

**Why one thread? We have many cores.** Because the rules are sequential. Two orders for the same share cannot both be first. With locks the threads take turns anyway and pay for it: measured here,
one thread does 6.3 million commands a second and four threads with a lock do 3.2 million. Parallel work goes around the thread: network, disk, replication, distribution.

**What if the one thread crashes?** Then the process ends, and the standby has the same commands. The thread itself holds nothing that is not in the journal, except what nobody was told.

**How does the standby know that it is equal?** Both compute a digest over all events. At every 1,024th command the primary sends its value. Different values stop the standby. Without that, a
small difference, such as a walk through a hash table in another order, would be found only after a takeover.

**The standby hears nothing. Is the primary dead?** It cannot know. So it asks a third place, and the answer is a conditional change: "raise the epoch from 4 to 5, if it is still 4 and I was in sync." The
primary needs the same place to go on alone. One of the two changes fails. Time decides only when they ask.

**Why not a lease?** A lease is safe only when the old leader stops in time. A program can be paused between "my lease is valid" and "send". Here the old leader needs a confirmation from the standby for every
answer, and a standby that took over does not confirm.

**How do you recover?** Snapshot, then commands after it. Here a node replays about 500,000 commands a second. The standby makes the snapshots, so the primary never stops for one.

**The member's answer got lost. What now?** The member repeats with the same client order id. The exchange remembers outcomes, also refusals, and that memory is part of the replicated state. Otherwise the repeat after
a takeover would become a second order, which is the worst moment for it.

**How do a hundred thousand people see the prices?** Not from the matching engine. It writes events once. Gateways read them, keep the public book and send pictures, at most ten a second. Slow viewers skip pictures.
Trades are never skipped.

## 6. Follow-up questions

| Question | Short answer |
|---|---|
| A market order meets an empty book? | It is cancelled. With few orders it stops at 10% from the last price |
| Is a cancel always successful? | No. It may arrive after the last fill. Both outcomes are correct, and the sequence decides |
| How do you add stop orders? | A second structure, sorted by trigger price. After each trade the same thread turns triggered ones into orders, in a fixed order. Everything inside the same command |
| An opening auction? | Collect orders without matching. At a timer **command** in the journal, find the price with the largest volume and trade all at that price |
| Why must the timer be a command? | A replay has no clock. Whatever depends on time must be in the sequence |
| Hidden (iceberg) orders? | Show a part; when it is used up, show the next part at the end of the queue |
| How do you avoid pauses by the garbage collector? | No objects on the hot path: 0 bytes for each command here, against 374 with the usual collections. A test guards it |
| Would you use Kafka as the sequencer? | For seconds or tens of milliseconds, yes: a partition is an ordered, replicated log. For less, the log belongs into the process |
| Could the database be the sequencer? | At a few hundred orders a second, yes, and I would do it |
| How do you deploy a new version? | Standby first, compare digests, let it take over. New rules only between two days |
| How do you test it? | A simple second implementation, and random streams through both. Sums of money. Kill the process for real. Cut the line |
| Is it fair? | One door, one ticket counter, one turn for each connection. Equal cable lengths in the building, if nanoseconds matter |
| What would kernel bypass change? | Tens of microseconds. First remove the disk from the path, otherwise nobody notices |
| How do you cut the exchange in pieces? | By instrument. Money is the problem: limits for each piece |

## 7. Common mistakes

- Starting with services and message brokers before the order book and the sequence are clear.
- A lock for each price level. A trade touches several levels and two accounts.
- Checking money in another service before the sequencer. Two orders pass the same check.
- Storing prices as floating point numbers.
- "The standby takes over after three missed heartbeats", without an answer to the broken line.
- Confirming before anything is safe, without saying so.
- Giving the average latency.
- Ordering by time stamps of several machines.
- Forgetting that cancels must be fast, and that members repeat orders.

## 8. What makes an answer very good

Say which promise each part keeps and what it costs. Connect numbers with decisions. Name the two failures at once that stop your design, and why stopping is right. And know where your design ends:
here at one core for all orders that share money.
