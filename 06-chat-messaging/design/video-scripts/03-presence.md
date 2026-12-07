# 3. Presence with expiring keys

Length: about 5 minutes (about 650 words). Checked against: [ADR 0003](../adr/0003-presence-ttl.md), `realtime/Presence.java`, [09 API](../09-api-catalogue.md) (`GET /api/v1/presence`), `application.yml` (`presence-ttl: 40s`), SPEC (ping at least every 15 s).
Acronyms spelled out: TTL (time to live), API.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. The green dot next to a name. It seems simple. It is surprisingly easy to get wrong, because computers crash without saying goodbye.

## Scene 2: Why connect and disconnect events fail (80 s)
**On screen:** INPUT: node 2 crashes with 10,000 users connected. RESULT: no disconnect events arrive; "online" counters are wrong forever.
**Narration:** The simple design: add a user to an online set when they connect, remove them when they disconnect. Now a node crashes, with ten thousand users on it. No disconnect event is ever sent. Those ten thousand stay online for ever. A design that depends on goodbye messages is wrong.

## Scene 3: Expire instead (100 s)
**On screen:** each connection is an entry with a score or expiry; heartbeat refreshes it; after 40 s without a heartbeat the entry is gone. Timeline: t = 0 connect; t = 15 ping; t = 30 ping; crash at t = 32; t = 70 the entry has expired.
**Narration:** The fix: every connection is an entry that expires. Any frame from the client, and pings at least every fifteen seconds, refresh it. The time to live is forty seconds. [pause] If a node crashes, nothing needs to be cleaned up. The entries simply run out. The price is staleness. After a crash, a user can look online for up to forty seconds.

## Scene 4: Per user, not per connection (60 s)
**On screen:** user u-A with phone and laptop: two entries; online if any entry is live.
**Narration:** A user may have a phone and a laptop. Each connection has its own entry, but presence is asked per user. A user is online if any of their devices is.

## Scene 5: Asking (60 s)
**On screen:** THE REQUEST: `GET /api/v1/presence?userIds=u-A,u-B` (up to 100). THE RESULT: `{"u-A":true,"u-B":false}`.
**Narration:** The request interface answers for up to one hundred users at a time. The request names the users. The result is a map, true for online, false for offline.

## Scene 6: A limit worth knowing (40 s)
**On screen:** Redis down: sends still stored and acknowledged; live delivery stops; presence call fails (5xx); clients sync after reconnect.
**Narration:** If Redis is unreachable, the presence call fails. Sends are still stored and acknowledged. Live delivery stops, and clients catch up from the database when they reconnect. Presence is a nice to have, not a promise.

## Scene 7: Closing (15 s)
**Narration:** Do not wait for goodbye. Let time clean up. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
