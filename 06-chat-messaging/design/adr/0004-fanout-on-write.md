# 0004 Fan-out on write, groups capped at 200
**Accepted.** A message is published to each member's channel at send time: reads are free, cost grows with group size. At 200 members this is 200 cheap publishes. Large channels (thousands) should instead be read-on-demand with a per-channel stream (the same trade as the news-feed project: fan-out on write vs on read).
