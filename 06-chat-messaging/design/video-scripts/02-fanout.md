# 2. Fan-out across nodes with Redis

Length: about 7 minutes (about 850 words). Checked against: [ADR 0002](../adr/0002-redis-fanout-best-effort.md), [ADR 0004](../adr/0004-fanout-on-write.md), `realtime/RedisFanout.java` (channel `chat:user:{id}`), `realtime/Hub.java`, `application.yml` (`max-group-members: 200`), [SPEC](../SPEC.md) section 3.
Acronyms spelled out: Redis pub/sub (publish and subscribe), ID (I D).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. A and B are in one conversation, but connected to different servers. How does a message get from one server to the other, fast?

## Scene 2: Publish and subscribe (80 s)
**On screen:** Redis channel `chat:user:u-B`; chat-2 subscribed because B is connected there; chat-1 publishes the message payload; Redis pushes it to chat-2.
**Narration:** Redis offers publish and subscribe. A node subscribes to a channel. Anyone who publishes to it reaches all subscribers. [pause] In this system each user has a channel, named chat colon user colon and the user's identifier. A node subscribes to the channel of every user connected to it. When a message is stored, the sending node publishes it, once for each member of the conversation.

## Scene 3: Fan-out on write (90 s)
**On screen:** INPUT: group of 5, message sent. RESULT: 5 publishes at send time; reading costs nothing extra. Table: group size 200 → 200 publishes; cap 200.
**Narration:** This is fan out on write. The work of reaching every member is done at send time. Reading is free. Here is the cost. A group of five means five publishes. A group of two hundred means two hundred. That is why groups are capped at two hundred. Beyond that, a channel with thousands of readers should be read on demand instead, the same trade made in the news feed project.

## Scene 4: Best effort is acceptable (110 s)
**On screen:** timeline: B's node reconnects to Redis for 2 seconds; publish during the gap is lost. B's client sees seq 41 then 43 → calls the sync API for seq 42.
**Narration:** Redis publish and subscribe forgets. If a node is briefly disconnected from Redis, messages published at that moment are lost to it. That sounds bad. But the message was already stored, with a sequence number. The client sees forty one, then forty three. It knows forty two is missing. It asks the server for the messages after forty one, and gets it. [pause] Streams or Kafka would add replay, but also management of consumer groups for every user. Here the database is already the replay log.

## Scene 5: Why per user, not per conversation (60 s)
**On screen:** per-conversation channel: node subscribes to thousands of channels; per-user channel: one subscription per connected user.
**Narration:** Why a channel for each user, and not for each conversation? A node only has to subscribe for users who are connected to it. Each user has the same number of channels, one, no matter how many conversations they belong to. The sender decides who the recipients are.

## Scene 6: Scale-out limits (60 s)
**On screen:** SPEC arithmetic: 1 M connections, 100 k messages/s, average 5 members → 500 k publishes/s; Redis about 1 M simple operations/s; shard Redis by user hash beyond that.
**Narration:** The design target is a million connections and a hundred thousand messages a second. With five members on average, that is five hundred thousand publishes a second. One Redis handles about a million simple operations. Beyond that, Redis is split by user. These are the design's numbers. None were measured.

## Scene 7: Closing (15 s)
**Narration:** Store it, publish it, and let the sequence number cover the gaps. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
