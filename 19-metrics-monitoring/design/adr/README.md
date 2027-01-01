# Decision records

| Nr | Decision | The question behind it |
|---|---|---|
| [0001](0001-pull-with-a-door-for-pushes.md) | Pull metrics, and keep a small door for pushes | pull or push? |
| [0002](0002-own-store-instead-of-sql.md) | A store of our own instead of SQL tables | why not PostgreSQL? |
| [0003](0003-bits-chunks-and-their-length.md) | Delta of delta, XOR, 120 samples a chunk | how small, and at what price? |
| [0004](0004-cardinality-is-limited-at-three-places.md) | Limits on the number of series, at three places | what kills such a system? |
| [0005](0005-histograms-instead-of-summaries.md) | Durations as histograms | histogram or summary? |
| [0006](0006-from-many-alerts-to-one-message.md) | From many alerts to one message | how do alerts stay readable? |
| [0007](0007-two-independent-servers.md) | Two servers that share nothing | replicate, or repeat? |
| [0008](0008-seven-numbers-a-window.md) | Seven numbers a window | what is kept of the past? |
| [0009](0009-plain-jdk-for-the-servers.md) | The JDK's own HTTP server | which framework? |
| [0010](0010-a-subset-of-promql.md) | A subset of PromQL | which language? |
