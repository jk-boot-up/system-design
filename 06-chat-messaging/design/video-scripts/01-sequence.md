# 1. Ordering messages: a per-conversation sequence

Length: about 6 minutes (about 780 words). Checked against: [ADR 0001](../adr/0001-row-lock-sequence.md), `store/ChatStore.java`, `core/ChatService.java`, [09 API](../09-api-catalogue.md), [14 capacity](../14-capacity-and-performance.md).
Acronyms spelled out: SQL, ID (I D), API.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Two people type at the same moment. Everyone in the conversation must see the same order. How does the system pick one?

## Scene 2: Why not timestamps (70 s)
**On screen:** INPUT: A at 10:00:00.120 on node 1; B at 10:00:00.118 on node 2 (clock 5 ms behind). RESULT: ordered by time, B's later message sorts first; two messages in the same millisecond tie.
**Narration:** Timestamps are the obvious choice. But clocks on two servers differ. Here a later message gets an earlier time. And two messages can land in the same millisecond, with a tie. Order by clock is unreliable.

## Scene 3: Why not one global counter (50 s)
**On screen:** one counter for all conversations → queue of unrelated senders; bottleneck.
**Narration:** A single counter for all conversations works, but it orders messages that have nothing to do with each other. And it becomes the bottleneck for every user in the system. We only need an order inside each conversation.

## Scene 4: Lock the conversation row (110 s)
**On screen:** SQL steps in one transaction: `SELECT … FROM conversations WHERE id = ? FOR UPDATE` → check membership → check `clientMsgId` → `seq = last_seq + 1` → `INSERT message` → `UPDATE last_seq` → commit. Two senders: B waits for A's commit, then gets 43.
**Narration:** The answer: lock one row, the conversation. Inside the transaction, read the last sequence, add one, store the message, and update the row. Two senders in the same conversation take turns. A gets forty two. B waits a few milliseconds, and gets forty three. [pause] Different conversations never wait for each other. And since the sequence is assigned inside the transaction, it has no gaps. A failed send leaves no hole.

## Scene 5: Retrying safely (80 s)
**On screen:** THE REQUEST: `send {clientMsgId:"m-77"}` twice. THE RESULT: first `ack seq 42 duplicate:false`; second `ack seq 42 duplicate:true`; same message, stored once.
**Narration:** A phone loses signal and sends again. Every send carries a client message identifier, chosen by the client. The same row lock makes the check safe: the second send finds the first. It returns the same sequence number, marked as a duplicate. The message is stored once. A retry is harmless.

## Scene 6: The limit (50 s)
**On screen:** "one transaction at a time per conversation: about 1,000 to 3,000 messages a second".
**Narration:** There is a limit. One conversation handles one send at a time, about a thousand to three thousand messages a second. Far above any human conversation. A broadcast channel with thousands of senders needs another design.

## Scene 7: The measurement (40 s)
**On screen:** 40 concurrent sends, 4 users, 2 nodes → seq 1..40.
**Narration:** The test checks it. Forty sends, four users, two nodes, all at once. The sequence is one to forty. No gap, no duplicate.

## Scene 8: Closing (15 s)
**Narration:** One lock, one counter, one order. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
