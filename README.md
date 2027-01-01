# System Design

Production-grade system designs. Each system has a specification, full design documents, animated walkthroughs and a working
reference implementation.

**The website: <https://jk-boot-up.github.io/system-design/>**, with every system and its animated walkthrough. Its front page is made by
`python3 tools/sitekit/site.py`; run it again after a system is added or a README changes.

| System | What it is |
|---|---|
| [URL shortener](01-url-shortener/README.md) | Short links that redirect at very high read rates |
| [Rate limiter](02-rate-limiter/README.md) | Decides in under a millisecond whether a request is allowed |
| [Pastebin and key-value store](03-pastebin-key-value-store/README.md) | A replicated store with quorums and vector clocks, and a pastebin on top |
| [Web crawler](04-web-crawler/README.md) | Polite, bounded crawling with one queue per host |
| [Notification system](05-notification-system/README.md) | Email, SMS and push from one idempotent API |
| [Chat and messaging](06-chat-messaging/README.md) | Real-time messages over WebSockets, in order and without gaps |
| [News feed](07-news-feed/README.md) | Fan-out on write for ordinary authors, on read for famous ones |
| [Ride sharing](09-ride-sharing/README.md) | Riders matched with nearby drivers |
| [Video streaming](10-video-streaming/README.md) | Uploads encoded into adaptive HLS and streamed |
| [Ticket booking](11-ticket-booking/README.md) | Seats held, paid for and never sold twice |
| [File storage and sync](12-file-storage-sync/README.md) | Files cut into chunks, stored once, synced across devices |
| [Typeahead](13-typeahead-autocomplete/README.md) | The ten most popular completions on every keystroke |
| [Payment system](14-payment-system/README.md) | Money moved exactly once, with books that always balance |
| [Message queue](15-message-queue/README.md) | A replicated log written by hand: what makes a message safe when brokers die or freeze |
| [Distributed cache](16-distributed-cache/README.md) | Answers kept in memory on many nodes, through stampedes, hot keys and the death of a node |
| [Unique identifier generator](17-unique-id-generator/README.md) | Names for billions of objects, from many nodes, without asking anybody |
| [Job scheduler](18-job-scheduler/README.md) | Jobs fired on time by exactly one node, without losing work when machines die |
| [Metrics and monitoring](19-metrics-monitoring/README.md) | A time-series store, its queries and its alerts, written by hand and checked against Prometheus |
| [Ad click aggregation](20-ad-click-aggregation/README.md) | A billion clicks a day, each counted exactly once, and bills that can be corrected |
| [Leaderboard](21-leaderboard/README.md) | Ranks among a million players |
| [Proximity service](22-proximity-service/README.md) | Places near a point with geohash, quadtree and curve cells, and friends on a live map |
| [Collaborative editor](23-collaborative-editor/README.md) | Several people type into one text at the same time, also without a connection, and all end with the same text |
| [Object storage](24-object-storage/README.md) | Files of any size on seven disks, cut and coded so that two of them may die |
| [Stock exchange](25-stock-exchange/README.md) | Orders matched by price and time on one thread, and nothing confirmed is lost when a node dies |
| [Hotel reservation](26-hotel-reservation/README.md) | The last room of a wanted night, sold once, with slow payments and overbooking |
| [Web search engine](27-web-search-engine/README.md) | From a few words to the ten best pages, while pages change and machines fail |
| [Distributed lock service](28-distributed-lock-service/README.md) | One holder at a time, agreed by five nodes, and safe even when a holder freezes |
| [Online judge](29-online-judge/README.md) | Programs of strangers in a locked cage, a fair queue and one verdict from many runners |
| [Online auction](31-online-auction/README.md) | One row decides the order: proxy bids, late bids, one ending and one payment |
| [E-commerce platform](e-commerce/README.md) | Online store: catalogue, search, cart, checkout saga, inventory, payments, reviews, recommendations, notifications, analytics |

More systems are being added as sibling folders.

## How systems stay independent

Every system is a self-contained folder. Adding, changing or deleting one never affects another.

| Concern | Rule |
|---|---|
| Files | Everything for a system lives in its folder: documents, services, deployment, tests and documentation tooling. Nothing refers to another system's folder. |
| Builds | Each service inside a system builds on its own (its own Gradle wrapper, Go module or Python project). There is no root build. |
| Documentation | Each system renders its own diagrams and HTML pages with its own `tools/`, scoped to its own folder. |
| CI | Workflows are named `<system>-<project>.yml` and triggered only by `paths: <system>/<project>/**`. |
| Local runtime | Each system's Docker Compose file sets `name: <system>`, so containers, networks and volumes never collide. Each system documents its host-port range in its README. |
| Kubernetes | Namespaces are prefixed with the system name (`e-commerce-shop`, `e-commerce-platform`, …). |
| Code | Package and module names include the system (`com.jkbootup.ecommerce.*`), so artefacts from different systems never clash. |

The only shared files at this level are this index and the generic `.gitignore`.
