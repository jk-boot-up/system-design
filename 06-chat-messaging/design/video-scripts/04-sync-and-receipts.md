# 4. Reconnecting, read cursors and receipts

Length: about 6 minutes (about 780 words). Checked against: [09 API](../09-api-catalogue.md) (`messages?afterSeq`, `read`, conversations list with `unread`), SPEC section 2 (`receipt`), `store/ChatStore.java`, `ChatService.java`.
Acronyms spelled out: API, WebSocket.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Phones go through tunnels. Laptops sleep. A chat must pick up where it left off, and tell people who has read what.

## Scene 2: The cursor (70 s)
**On screen:** per member, per conversation: `last_read_seq`. Conversation list item: `{id, kind, title, lastSeq: 44, lastReadSeq: 41, unread: 3}`.
**Narration:** Each member has a read position in each conversation, a sequence number. Here the last message is forty four, and this member has read up to forty one. The service reports three unread. The position can only move forward.

## Scene 3: Catching up (110 s)
**On screen:** INPUT: client reconnects; last seq it holds: 41. THE REQUEST: `GET /api/v1/conversations/c1/messages?afterSeq=41&limit=500`. THE RESULT: messages 42, 43, 44, oldest first.
**Narration:** Here is the input. B was offline. It reconnects, and knows the last message it holds is forty one. [pause] The request asks for messages after sequence forty one, up to five hundred. The result is messages forty two, forty three and forty four, oldest first. The client appends them, and the conversation is complete. [pause] The same call repairs a gap seen while connected. There is one recovery path, for every kind of loss.

## Scene 4: Marking as read (80 s)
**On screen:** client sends `read {conversationId:"c1", seq:44}`; server stores the cursor (never backwards) and broadcasts `receipt {conversationId, userId:"B", readSeq:44}` to the other members.
**Narration:** When B reads, the client sends a read frame, with the sequence. The service stores it. If the number is lower than the one already stored, it is ignored, because the cursor never moves back. Then the other members receive a receipt, saying B has read up to forty four.

## Scene 5: Access control on every call (60 s)
**On screen:** non-member → `403 NOT_A_MEMBER`; unknown conversation → `404`.
**Narration:** Every one of these calls checks membership. Someone who is not in the conversation gets four zero three. They cannot read messages, send, or move a cursor. A test checks this.

## Scene 6: What this does not do (40 s)
**On screen:** "no push to offline users; no message edit or delete; no search".
**Narration:** Be clear about the edges. A user who is offline gets no push alert. That could call the notification project. There is no edit, delete, or search.

## Scene 7: Closing (15 s)
**Narration:** One number per member, and one call to catch up. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
