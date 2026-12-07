# 0. Chat: nodes, WebSockets, PostgreSQL and Redis

Length: about 8 minutes (about 1,000 words). Checked against: [HLD](../01-high-level-design.md), [SPEC](../SPEC.md) section 2, [11 diagrams](../11-system-module-service-diagrams.md), [09 API](../09-api-catalogue.md), `application.yml`.
Acronyms spelled out: WebSocket (a two-way connection over HTTP), HTTP, REST, JSON (JavaScript Object Notation), API, ID (I D).

## Scene 1: Opening (20 s)
**On screen:** title; two phones exchanging bubbles.
**Narration:** This video is presented by Jayasekhar Konduru. A chat message looks small. But it must arrive in order, appear once, reach people on different servers, and survive a phone that goes offline. Here is how this system does all four.

## Scene 2: The pieces (90 s)
**On screen:** system diagram: User A ⇄ chat-1 (:19681), User B ⇄ chat-2 (:19682); both → PostgreSQL (:19632) and Redis (:19679).
**Narration:** There is one service, started twice in the demo. The two copies are identical. Any user can connect to any copy, so no sticky routing is needed. [pause] PostgreSQL stores the truth: conversations, members, messages, and each member's read position. Redis carries two things: live delivery between the copies, and who is online. [pause] Users connect with a WebSocket, a two way connection, for live messages. A normal request interface handles the rest, such as listing conversations.

## Scene 3: The protocol (80 s)
**On screen:** client → server frames: `send`, `read`, `typing`, `ping`. Server → client: `ack`, `message`, `receipt`, `typing`, `pong`, `error`. Example: `{"type":"send","conversationId":"c1","clientMsgId":"m-77","body":"hello"}`.
**Narration:** The live protocol is a few small J S O N frames. The client can send, mark a conversation as read, say it is typing, and ping. The server answers with an acknowledgement, a message, a read receipt, a typing notice, a pong, or an error. [pause] Every send carries a client message identifier. We will see why.

## Scene 4: One message (110 s)
**On screen:** INPUT: A sends `hello` in conversation `c1`. Steps: lock conversation row → `seq = last_seq + 1` → insert → commit → `ack` seq 42 to A → publish to each member's channel → chat-2 delivers to B. RESULT: B receives `message {seq:42, body:"hello"}`.
**Narration:** Here is the input. A says hello. [pause] The node starts a transaction and locks the conversation. It takes the next sequence number, forty two, and stores the message. Only after the commit does it answer A with an acknowledgement. Then it publishes to each member, through Redis. The other node holds B's connection, and delivers. [pause] Here is the result. B receives the message with sequence forty two.

## Scene 5: Why it is reliable enough (80 s)
**On screen:** rule box: "stored first, delivered second"; "a gap in `seq` means: ask the server".
**Narration:** The order matters. The message is stored before anyone is told. Live delivery through Redis can fail, and that is allowed. Each message has a sequence number. If a client sees a gap, or reconnects, it asks the server for the messages after the last one it has. The database is the log, and live delivery is only a shortcut.

## Scene 6: The proof (60 s)
**On screen:** results: 40 concurrent sends from 4 users across both nodes → sequence 1 to 40, no gap, no duplicate. 150 rapid frames from one connection → `RATE_LIMITED`.
**Narration:** The tests run on two real nodes. Forty sends from four users, across both nodes at the same time, got the sequence one to forty, with no gap and no repeat. A hundred fifty rapid frames from one connection were limited. [pause] These are correctness results. Nothing was measured at the scale of a million connections.

## Scene 7: What is open (50 s)
**On screen:** list: real identity provider; groups over 200; encryption; media; push for offline users; search; connection-count load test.
**Narration:** Open items are written down. Tokens come from a development endpoint, not a real identity provider. Groups are capped at two hundred members. There is no end to end encryption, no media, no push to offline users, and no search.

## Scene 8: Closing (15 s)
**Narration:** Store first, deliver second, and let the sequence number heal the gaps. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
