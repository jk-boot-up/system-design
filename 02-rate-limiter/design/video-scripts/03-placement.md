# 3. Where to put the limiter

Length: about 5 minutes (about 650 words). Checked against: [ADR 0003](../adr/0003-placement.md), [HLD](../01-high-level-design.md), `application.yml` (`fallback-instances`).
Acronyms spelled out: HTTP, API.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. The same limit can live in three places. The choice changes what the limit means, and what can go wrong.

## Scene 2: Option one, inside each service (80 s)
**On screen:** three service boxes each with a private counter; a client sending to all three; label "limit 100 × 3 pods = 300".
**Narration:** Option one: a library inside each service, with its own memory. It adds no network call. But each copy counts alone. A limit of one hundred, with three copies, is really up to three hundred, depending on where the requests land. And every service must carry the same rules.

## Scene 3: Option two, at the gateway with a shared store (80 s)
**On screen:** Gateway → Redis counter shared. Label "one place, global per key; the gateway depends on the store".
**Narration:** Option two: the gateway keeps the counters in a shared store. One place, and the limit is global for each key. The cost is coupling. Rules and algorithms live inside the gateway, and the gateway depends on the store.

## Scene 4: Option three, a separate decision service (100 s)
**On screen:** any caller → ratelimit-service → Redis. Label "about one extra hop".
**Narration:** Option three, the one chosen: a separate decision service. Any caller can ask it, a gateway, a background job, or another service. Rules and algorithms change in one place. Every caller shares the same state per key. [pause] The cost is one extra hop, about a millisecond. That is why the decision budget is five milliseconds.

## Scene 5: The best of option one stays (70 s)
**On screen:** the same Java algorithms in memory as local fallback; `fallback-instances` = number of pods.
**Narration:** Option one is not thrown away. The in memory algorithms are kept as the local fallback. If the shared store is gone, each instance enforces its share of the limit: the limit divided by the number of instances, rounded up. The setting is called fallback instances.

## Scene 6: Closing (15 s)
**Narration:** Decide where the truth lives, then decide what happens without it. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
