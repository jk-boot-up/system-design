# 0. The Dynamo-style store and the pastebin on top

Length: about 7 minutes (about 900 words). Checked against: [HLD](../01-high-level-design.md), [11 diagrams](../11-system-module-service-diagrams.md), [09 API](../09-api-catalogue.md), `tests/e2e/smoke.sh`.
Acronyms spelled out: API, HTTP, TTL (time to live), RAM (random access memory), REST not used.

## Scene 1: Opening (20 s)
**On screen:** title; a pastebin page and, behind it, four small nodes in a ring.
**Narration:** This video is presented by Jayasekhar Konduru. A pastebin lets you save some text and share a link. Here, the text is stored in a database we built ourselves, a small copy of the ideas behind Amazon's Dynamo. In this video we see both, and why they fit together.

## Scene 2: The pastebin in two requests (90 s)
**On screen:** left box THE REQUEST: `POST /api/v1/pastes` `{"content":"hello"}` to port 19280. Right box THE RESULT: `201` with `id` (twelve characters), `url`, `expiresAt` seven days ahead, `deleteToken` shown once. Below: `GET /api/v1/pastes/{id}` → `200`.
**Narration:** Here is the request. A client posts some text. [pause] Here is the result. The service answers two zero one, with a twelve character id, a link, an expiry seven days away by default, and a delete token, shown only once. Reading it back is a get request with the id.

## Scene 3: Why not a normal database (60 s)
**On screen:** two columns. NORMAL: one primary; failure → pause while a new leader is elected. THIS STORE: no leader; any node takes any request.
**Narration:** A normal database has a leader. If it fails, writes pause until a new leader is chosen. A paste is written once and never changed. It can live with a short delay before every copy agrees. What it cannot live with is refusing a paste. So this store has no leader. Every node is equal, and any node can take any request.

## Scene 4: The cluster (80 s)
**On screen:** four nodes `kv1` to `kv4` on ports 19201 to 19204 around a ring; paste-service on 19280 with an arrow to any one of them.
**Narration:** The compose cluster has four nodes. Each knows the whole ring from its configuration. There is no metadata service and no proxy. The paste service sends a request to any node. That node becomes the coordinator for that request. It finds the three nodes that own the key, and talks to them. If the first node it tries is down, the paste service tries another.

## Scene 5: Three settings that matter (70 s)
**On screen:** `n: 3`, `r: 2`, `w: 2`, `virtual-nodes: 128`, `sloppy-quorum: true`.
**Narration:** Three numbers define the behaviour. N is three: every key is kept on three nodes. W is two: a write succeeds when two nodes confirm. R is two: a read succeeds when two nodes answer. Because two plus two is more than three, any read overlaps any write. [pause] And the cluster is set to sloppy, which we explain later.

## Scene 6: The failure test (90 s)
**On screen:** smoke test output: node stopped; `20 of 20 pastes written and read`; node restarted empty; `14 of 20 delivered by hinted handoff within 30 s`.
**Narration:** The end to end test stops one node. Twenty pastes are written and read back. Then the node starts again, with empty memory. Within thirty seconds it has received fourteen of the twenty pastes. Those are the ones it is supposed to hold. The other six belong to other nodes. [pause] That is the whole promise in one test: one node down, and nobody notices.

## Scene 7: The honest gap (40 s)
**On screen:** red banner "in memory only".
**Narration:** One gap is large. The store keeps data in memory. One node can be lost, and restarted, without losing anything. But if all three copies of a key restart together, the key is gone. A write ahead log is the next step. We say it in the project status, and we say it here.

## Scene 8: Closing (20 s)
**Narration:** No leader, three copies, two to agree, and an honest list of what is missing. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
