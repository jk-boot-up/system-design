# Plan
Goals: a working, tested Dynamo-style store whose behaviour under failure is demonstrated, plus a pastebin on top. Teach partitioning, replication, and consistency vs availability.

| # | Milestone | Status |
|---|---|---|
| M1 | Design documents, ADRs | ✅ |
| M2 | Core: ring, clocks, coordinator, hints, read repair (failure-injection tests) | ✅ |
| M3 | HTTP nodes, 3-node cluster test with kills | ✅ |
| M4 | paste-service | ✅ |
| M5 | Compose, k8s, CI, end-to-end test | ✅ |
| M6 | Durability (write-ahead log + snapshot) | ⏳ |
| M7 | Anti-entropy, dynamic membership, load test | ⏳ |
