# Prerequisites

| Needed for | What |
|---|---|
| Everything in containers | Docker with Compose 2.24 or later; about 2 GB of free memory for it; ports 21700, 21710 to 21713 and 21732 |
| Tests, benchmark, load test | JDK 25. Gradle comes with the wrapper |
| Smoke test and demo | bash, curl, python3 |
| The documents (only to change them) | Node 22 with Playwright |

Images: `postgres:18.7-alpine`, `eclipse-temurin:25-jdk`, `eclipse-temurin:25-jre`. The pages to search are generated; nothing is downloaded from the web.

Required settings outside compose: `SEARCH_ROLE`, `SEARCH_INTERNAL_TOKEN` and, for the root, `SEARCH_ADMIN_TOKEN` and `SEARCH_REPLICAS`. All settings with their defaults are in `SearchProperties.java`.
