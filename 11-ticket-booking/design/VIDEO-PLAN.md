# Video plan

How ticket booking is taught on video. The video rules are the same for every system in this repository, and follow the security repository's video standard: videokit, Piper `en_US-amy-medium` at speed 0.8, −16 LUFS, 1920×1080 layout encoded at 3840×2160, real values on screen, acronyms spelled out, third-person credit. **Files are prepared, never uploaded**; each video gets an upload sheet in `docs/youtube.md`. Nothing here is rendered yet; scripts come first.

| # | Video (5 to 10 min) | Built from | Real values shown |
|---:|---|---|---|
| 0 | Ticket booking: holds, payment, confirmation | [HLD](01-high-level-design.md), [11 diagrams](11-system-module-service-diagrams.md) | booking-1 20181, booking-2 20182 |
| 1 | The seat row is the lock | [ADR 0001](adr/0001-seat-row-is-the-lock.md) | 50 racers, one seat |
| 2 | Holds and lazy expiry | [ADR 0002](adr/0002-lazy-expiry.md), [07 state](07-state-diagrams.md) | an expired hold taken without a sweeper |
| 3 | Payment outside the transaction, refunds on a lost race | [ADR 0003](adr/0003-payment-outside-transaction.md), [ADR 0005](adr/0005-simulated-payments.md) | a slow payment refunded |
| 4 | Avoiding deadlocks with ordered locks | [05 sequence](05-sequence-diagrams.md) | overlapping triples of seats |
| 5 | The waiting room and the on-sale rush | [ADR 0004](adr/0004-redis-waiting-room.md), [14 capacity](14-capacity-and-performance.md) | 300 buyers, 100 seats, none double-sold |

**Scripts:** written in [video-scripts](video-scripts/README.md) and checked against the code.

**Order of work:** scripts written and checked against the code and tests, then video 0 rendered and reviewed with the author, then the rest, then one upload sheet each. The long course video is assembled last from the final parts.

**Done when:** every script is checked against the code, every video renders with `.mp4`, `.srt`, thumbnail and sheet, and nothing is uploaded.
