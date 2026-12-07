# 0004 Single process first (a known gap)
**Accepted for version 1.** The engine runs in one process with in-memory state; a restart loses running crawls. The structure matches the distributed design (the frontier is already host-keyed, so partitioning by host hash is a routing change plus a durable queue), but that is not built. Not claimed: throughput numbers.
