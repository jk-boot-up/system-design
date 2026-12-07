# 06 Flow diagrams
**Inbound WebSocket frame**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams.light.svg">
</picture>
**Delivering to a member's connection**: node receives a Redis message → `Hub` finds the member's local sessions → each session has a bounded send buffer (512 KiB, 5 s send limit) → if it overflows the connection is closed (ADR 0006) so one slow client never stalls others; the client reconnects and syncs.
**Direct conversation creation**: `direct_key = sorted(a|b)` with a UNIQUE index: two simultaneous creations → one wins, the other gets the existing conversation (200).
