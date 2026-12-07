# 3. Quorums, sloppy quorum, hinted handoff, read repair

Length: about 9 minutes (about 1,100 words). Checked against: [ADR 0003](../adr/0003-sloppy-quorum.md), `core/Coordinator.java`, `core/HintStore.java`, `application.yml` (n 3, r 2, w 2, stand-ins 2, timeout 500 ms, hint capacity 100,000), [14 capacity](../14-capacity-and-performance.md).
Acronyms spelled out: TTL, API, R and W (read and write quorum sizes).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Three copies, two must agree. Simple. But what happens when a copy is down? This is where the design shows its character.

## Scene 2: The write path (100 s)
**On screen:** INPUT: `PUT key` to kv1. Coordinator sends to replicas kv3, kv1, kv4 in parallel. RESULT: acks from kv1 and kv4 → `200 {"replicaAcks":2,"hintedAcks":0}`; kv3 still pending.
**Narration:** Here is the input. A write arrives at node one, which becomes the coordinator. It sends the version to all three owners at once. [pause] Here is the result. As soon as two have confirmed, the write is a success. The response says how many real replicas confirmed, and how many hints were stored.

## Scene 3: The read path and why two plus two works (90 s)
**On screen:** write quorum {kv1, kv4}; read quorum {kv3, kv4}; the overlap kv4 is highlighted.
**Narration:** A read asks the same three and waits for two answers. Any two nodes out of three share at least one node with any other two. So a read always meets at least one node that saw the last confirmed write. The coordinator merges the answers and returns the newest. [pause] That holds with real replicas only.

## Scene 4: A replica is down (110 s)
**On screen:** INPUT: kv3 stopped. Write goes to kv1, kv4 (2 acks) and kv3 fails. RESULT: coordinator hands a copy to stand-in kv2 with a hint "this belongs to kv3". `hintedAcks: 1`.
**Narration:** Now kv three is down. The coordinator tries it, and it does not answer within five hundred milliseconds. If a write could not get two real answers, strict mode refuses it. [pause] Sloppy mode does better. The coordinator hands the copy to the next node on the ring, a stand in, kv two, with a note: this belongs to kv three. That stored copy is a hint. The write is accepted, and the paste is safe on three nodes, though one is not the right one.

## Scene 5: Hinted handoff (90 s)
**On screen:** timeline: kv3 returns; scheduled job on kv2 sends hint; kv3 stores; hint removed. Smoke test line: `14 of 20 delivered within 30 s`.
**Narration:** A scheduled job on the stand in keeps trying to deliver hints. When kv three comes back, kv two sends it the copy, and deletes the hint. The test stopped a node, wrote twenty pastes, and restarted the node empty. In thirty seconds it received fourteen, exactly those it owns. [pause] The hint store holds up to one hundred thousand hints. If it fills, new hints are refused, and read repair is the safety net.

## Scene 6: The price of sloppy (80 s)
**On screen:** two-line contrast. STRICT: refuses when fewer than 2 real replicas are up; read always sees last write. SLOPPY: accepts; overlap guarantee lost until hints are delivered.
**Narration:** Sloppy has a price, and the code says so. A write stored on a stand in counts toward the two. But the stand in is not on the read path. So until the hint is delivered, a read could miss it. [pause] For a paste service, accepting the paste matters more than reading it back at once. And reads still need two real replicas. In a double failure, a read answers five zero three, not a stale value.

## Scene 7: Read repair (80 s)
**On screen:** read: kv1 has v2, kv4 has v1 (older). RESULT: coordinator returns v2 and writes v2 to kv4.
**Narration:** Reads heal the cluster. When the replies disagree, and one version is older, the coordinator sends the newer version to the stale replica. That is read repair. It means data that is read often is repaired quickly. Data that is never read stays stale. That is why anti entropy, a background comparison, is on the open list. It is not built.

## Scene 8: Closing (15 s)
**Narration:** Two out of three, a stand in when needed, a hint to hand over, and repair on read. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
