# Prerequisites

| Tool | Version used here | For |
|---|---|---|
| Docker with Compose | 4 GB for its virtual machine; the stack uses at most 896 MB | Local stack, container tests |
| JDK | 25 | Tests, load test (`java LoadTest.java`), benchmarks |
| bash, curl, python3 | bash 3.2 is enough | `run.sh`, smoke test, demonstration |
| kubectl | any current version | Only to render the Kubernetes files |
| Node.js | 22 or newer | Only to render the documents again (`tools/docs.sh`) |

Gradle comes with the wrapper (9.9.4). The first build downloads libraries and container images; after that everything works without a network.

Free ports on 127.0.0.1: 20732 (PostgreSQL), 20733 (index benchmark), 20781 and 20782 (nodes).
