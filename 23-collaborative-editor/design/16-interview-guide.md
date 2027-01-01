# Interview guide

## The question

"Design a text editor in which several people write in the same document at the same time."

## Questions to ask first

| Question | Why it matters | Assumed here |
|---|---|---|
| Plain text or rich text, tables, comments? | Marks and tables need rules of their own for merging | Plain text; how to add marks is discussed |
| How many people in one document? | The work grows with writers times readers | Usually 2 to 5, at most about 100 writers |
| Must people be able to work offline? For how long? | Minutes can be handled by transforming edits, days hardly | Yes, for any time |
| May the server read the text? | Without that, clients must do the server's work | Yes |
| How large does a document get? | Decides between "send everything" and "load in parts" | Up to a million letters |
| How fast must others see an edit? | One region or many | 200 ms within one region |
| Is history needed? | Decides whether the log may be cut | Only undo of one's own edits |

Say early what the difficult point is: *each writer looks at an old version, and still all must end with the same text, without waiting for each other*. That tells the interviewer where you will spend the time.

## A plan for 45 minutes

| Minutes | Topic |
|---|---|
| 0–5 | Questions, scope, the difficult point |
| 5–10 | Estimate: connections, edits a second, storage |
| 10–15 | Interface: hello, update, receipt; what is a position? |
| 15–27 | The merge: why positions fail, transformation or names, the tree, tombstones |
| 27–35 | The server: one order for each document, storing, telling, catching up |
| 35–41 | Failures: lost answer, dead server, offline; snapshots |
| 41–45 | A crowd on one document, several regions, questions |

## The estimate

One million people a day, 5 % of them at the busiest moment: 50,000 connections. One in five is typing: 10,000 people, about 3 keys a second each (40 words a minute): **30,000 updates a second**. With two other readers for each document that is 60,000 messages out, about 110 bytes each: 6.6 MB a second. Nothing here is large except the number of small transactions. So the design should make one transaction carry several updates where it can, and the data should be split by document.

Storage: 1,000,000 people × 2,000 keys = 2 billion updates a day, about 100 bytes each with the row around it: 200 GB a day. That is why the log is cut after snapshots. What stays is about two snapshots and a thousand updates for each document. [Capacity](14-capacity-and-performance.md) has the full arithmetic.

## The central choice

**Operational transformation**: edits carry positions, and an edit that was made without knowledge of another is shifted before it is applied. With a central server that puts all edits in one order, the rules stay manageable. Letters need no names and there are no tombstones. The price: every pair of kinds of edits needs a rule, a client that was away must be transformed against everything it missed, and proofs are famously easy to get wrong.

**Names (CRDT)**: every letter has a name for ever, and edits refer to names. Merging is the same as collecting facts. The price is memory for names and tombstones, and an algorithm that is hard to explain in one sentence.

Here names win for one reason above all: an edit can be applied to any version, so *any* server may take it, resent edits are harmless, and offline time costs nothing. If the product had only short sessions, always online, on one server for each document, transformation would be a good choice as well. See [ADR 0001](adr/0001-names-instead-of-positions.md).

## Going deeper

**How is the place of a new letter chosen?**
To the right of its left neighbour if that has no right child, otherwise to the left of its right neighbour. Siblings are ordered by name. Draw "ct" with "a" and "u" typed into the middle: both hang left of t, and everybody reads "caut".

**Why not remember only the left neighbour?**
Then two words typed backwards at the same place come out mixed letter by letter ("emgiglsk"). Backwards typing sounds rare, but every jump back to insert something before the last insertion does it. With two sides, a word is a chain either way.

**Does a name for each letter not cost far too much?**
Not if runs are stored as one object. How much that helps depends on corrections, because each one breaks a run. In our simulation, where one key press in seven is a correction, a run covers about 3 letters and a snapshot is 4 times the plain text. That is the bad end: 216,000 letters with all their past fit into 871 KB and open in 65 ms.

**Can tombstones ever be removed?**
Only if no edit can still arrive that hangs on them. With people who are offline for weeks nobody can know that. So: drop the text at once, join tombstones to runs, keep the skeleton. If a document must be cleaned, copy its text into a new one and make edits of the old one impossible.

**If the merge needs no order, why have a sequence number?**
For everything around the merge. "I have read up to 812" is one number. Without order a client would send a list with one entry for each site, and cutting the log would need agreement on what everybody has seen.

**Where exactly is the sequence number given?**
In the database, under a lock on the document's row, held until the commit. A database sequence would give 813 before 812 is visible, and a reader would skip 812 for ever. This is a favourite trap.

**The server commits and dies before it answers. What now?**
The client sends the edit again, to any server. Its site and counter say that it is known. This works because the check happens under the same lock as the append.

**What is lost if the message bus loses messages?**
Time. The bus says "there is something new"; what is new is read from the log. A question to the database every two seconds finds what the bus lost.

**How does undo work with others around?**
Per person, as a new edit: undoing typed text deletes it, undoing a deletion types it again under new names. Rewinding is impossible, because others have built on it.

**How does a cursor of somebody else stay right?**
It names the letter to its left. It never needs correction, whatever is typed before it. If the letter is deleted, its tombstone still has a position.

**A server dies. What happens to the others?**
All its people come at once, and each connection costs memory. Without a limit the next server dies too, and then the next. So: a limit for each server, a refusal that the client understands, a random wait before coming back, and enough spare room for one missing server. Our first load test showed exactly this chain.

## Questions that often follow

**How would you add bold text?** As marks that name their first and last letter and the kind of format, with the newest mark winning for each letter. The delicate question is whether text typed at the edge becomes bold. That is a property of the mark: bold grows at its end, a link does not.

**A thousand people watch one document.** Watching costs one message each, for each batch. Gather edits for 50 to 100 ms before telling, and put servers that only read between the writer's server and the watchers. The lock is not the problem, the messages are.

**A thousand people write in one document.** Then the lock becomes the narrow place, with the time of a commit times the number of batches. Batches grow with the load, so it holds longer than one expects. Beyond that: one owner server for this document that keeps the order in memory and commits larger groups. But first ask what a thousand people do in one text.

**Several regions?** Each document gets a home region that orders its log. Typing is still immediate everywhere, because it is local. Only seeing others takes the distance. Several logs for one document would also work with this merge, at the price of one number for each region.

**Could clients talk to each other directly?** The merge allows it. But then who checks rights, who stores, and how does somebody join when nobody else is there? A server answers all three.

**How do you test this?** Random edits from several writers, with random delay, order and repetition, and the comparison of all texts at the end; fixed seeds so that a failure can be repeated. And the same recorded sessions for every implementation of the algorithm.

**Would you write this yourself?** For a product, take a proven library such as Yjs or Automerge first, and spend the time on the server and the editor around it. Here it is written by hand because it is the subject.

## Mistakes that are often made

- Starting with WebSocket, Kafka and microservices, and never saying what happens to two edits at the same place.
- Locking paragraphs. It is easy, and it is a different product.
- "The last writer wins" for a whole text: a letter typed at the same moment as another would delete a page.
- Saying "we use a CRDT" and stopping there. Tombstones, names, snapshots and catching up are where the work is.
- Waiting for the server before a letter appears.
- Sending a receipt before the commit.
- Forgetting that the client's answer can get lost as well as its question.
- Promising that merged text makes sense. It has all the letters; the sense is for people.
